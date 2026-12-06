"""Latest-only corrections grant new steps; new donations follow recorded waiver habits."""
import unittest,uuid,sqlite3
from pathlib import Path
from integration import SystemTests,PASSWORD
LEAF='gift66e7d1f75cda4ddd93ef092ecfa59178'
class LatestDonationTests(SystemTests):
 def test_policy(self):
  a=self.client();u=self.client();self.assertEqual(self.call(a,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  cfg=self.call(a,'/api/config?admin=1')[1];config=cfg['draft'];config['categories'].append({'id':LEAF,'enabled':True,'order':4,'icon':'✧','cover':''});config['fields'][LEAF]=[]
  self.assertEqual(self.call(a,'/api/config','POST',{'config':config,'revision':cfg['revision'],'action':'publish'})[0],200)
  # Import keeps the existing initial qualification policy.
  self.assertEqual(self.call(a,'/api/donors/import','POST',{'csv':'姓名,郵箱,本次捐款金額,捐款日期\nLatest Test,latest-new@example.com,5000,2026-12-01','action':'import'})[0],200)
  d=next(d for d in self.call(a,'/api/donors')[1]['donors'] if d['email']=='latest-new@example.com');did=d['id'];self.call(u,'/api/auth/login','POST',self.call(a,'/api/accounts','POST',{'donorId':did})[1])
  profile=lambda:self.call(u,'/api/profile')[1]['donor']
  entries=lambda:self.call(a,'/api/donors/donations?id='+did)[1]['entries']
  original=entries()[0]['id'];self.assertEqual(profile()['entitlements']['tree']['remaining'],1)
  # Make this a monthly profile; saved old choices must not suppress newly granted allowances.
  self.assertEqual(self.call(a,'/api/donors','PATCH',{**profile(),'donorType':'monthly'})[0],200)
  for cat in ['tree','airport','card',LEAF]:
   code,r=self.call(u,'/api/rewards/forfeit','POST',{'requestId':str(uuid.uuid4()),'category':cat,'quantity':1,'all':True});self.assertEqual(code,200,r)
  old_choices=profile()['benefitChoices'];self.assertTrue(all(c['grantVersion']==0 for c in old_choices.values()))
  waivers=self.call(a,'/api/donors/forfeitures?id='+did)[1]['records'];self.assertEqual(len(waivers),4)
  def edit(entry,amount,operation=None,revision=None):return self.call(a,'/api/donors/donations','PATCH',{'donorId':did,'entryId':entry,'operationId':operation or str(uuid.uuid4()),'donationAmount':str(amount),'revision':revision or profile()['revision']})
  op=str(uuid.uuid4());rev=profile()['revision'];code,r=edit(original,10000,op,rev);self.assertEqual(code,200,r)
  self.assertEqual(profile()['cumulativeDonation'],10000)
  for cat in ['tree','airport',LEAF]:self.assertEqual(profile()['entitlements'][cat]['remaining'],1)
  self.assertEqual(profile()['entitlements']['card']['remaining'],0) # unchanged lifetime certificate cap
  self.assertEqual(profile()['benefitGrantVersion'],1);self.assertEqual(profile()['benefitChoices'],old_choices)
  self.assertEqual(edit(original,10000,op,rev)[0],200);self.assertEqual(edit(original,10000)[0],200);self.assertEqual(profile()['benefitGrantVersion'],1)
  self.assertEqual(edit(original,5000)[0],200);self.assertEqual(profile()['cumulativeDonation'],5000);self.assertEqual(edit(original,10000)[0],200);self.assertEqual(profile()['benefitGrantVersion'],1)
  self.assertEqual(edit(original,14999)[0],200);self.assertEqual(profile()['benefitGrantVersion'],1)
  self.assertEqual(edit(original,15000)[0],200);self.assertEqual(profile()['benefitGrantVersion'],2);self.assertEqual(profile()['entitlements']['tree']['remaining'],2)
  def add(amount):
   id=str(uuid.uuid4());rev=profile()['revision'];body={'donorId':did,'entryId':id,'donationAmount':str(amount),'donationDate':'2026-12-06','revision':rev}
   code,r=self.call(a,'/api/donors/donations','POST',body);self.assertEqual(code,200,r);self.assertEqual(self.call(a,'/api/donors/donations','POST',body)[0],200);return id
  newer=add(5000);self.assertEqual(profile()['cumulativeDonation'],20000);self.assertEqual(profile()['entitlements']['tree']['remaining'],2)
  self.assertEqual(edit(original,20000)[0],409)
  self.assertEqual([r['id'] for r in entries() if r['canCorrect']],[newer])
  # Historical retries still succeed without granting again after a newer donation was added.
  self.assertEqual(edit(original,10000,op,rev)[0],200);self.assertEqual(profile()['cumulativeDonation'],20000)
  self.assertEqual(edit(newer,10000)[0],200);self.assertEqual(profile()['cumulativeDonation'],25000);self.assertEqual(profile()['entitlements']['tree']['remaining'],3)
  last=add(4999);self.assertEqual(profile()['cumulativeDonation'],29999);self.assertEqual(profile()['entitlements']['tree']['remaining'],3)
  self.assertEqual(edit(last,5000)[0],200);self.assertEqual(profile()['cumulativeDonation'],30000);self.assertEqual(profile()['entitlements']['tree']['remaining'],4)
  # New post-grant choices record the current version, while keeping old waiver dates.
  code,r=self.call(u,'/api/rewards/forfeit','POST',{'requestId':str(uuid.uuid4()),'category':'tree','quantity':4,'all':True});self.assertEqual(code,200,r)
  self.assertEqual(profile()['benefitChoices']['tree']['grantVersion'],profile()['benefitGrantVersion'])
  self.assertTrue(all(w in self.call(a,'/api/donors/forfeitures?id='+did)[1]['records'] for w in waivers))
  self.assertEqual(self.call(u,'/api/donors/donations','PATCH',{'donorId':did,'entryId':last,'operationId':str(uuid.uuid4()),'donationAmount':10000,'revision':profile()['revision']})[0],403)
  before=profile();self.stop();self.start();self.assertEqual(profile(),before)
  with sqlite3.connect(Path(self.temp.name)/'donate.sqlite') as db:
   total=db.execute("SELECT SUM(COALESCE(c.amount_minor,e.delta_minor)) FROM donation_entries e LEFT JOIN donation_entry_corrections c ON c.entry_id=e.id WHERE e.donor_id=? AND e.source<>'admin-correction'",(did,)).fetchone()[0];self.assertEqual(total,3000000)
 def test_new_donations_follow_existing_rules(self):
  a=self.client();self.call(a,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})
  csv='姓名,郵箱,本次捐款金額,捐款日期,捐款類型\nMonthly Ledger,monthly-ledger@example.com,3000,2026-12-01,monthly'
  self.assertEqual(self.call(a,'/api/donors/import','POST',{'csv':csv,'action':'import'})[0],200)
  d=self.call(a,'/api/donors?search=monthly-ledger')[1]['donors'][0];did=d['id']
  code,r=self.call(a,'/api/donors/donations','POST',{'donorId':did,'entryId':str(uuid.uuid4()),'donationAmount':'7000','donationDate':'2026-12-02','revision':d['revision']});self.assertEqual(code,200,r);self.assertEqual(r['donor']['cumulativeDonation'],10000);self.assertTrue(r['donor']['benefitEligible'])
  csv=csv.replace('3000','2000').replace('2026-12-01','2026-12-03');code,r=self.call(a,'/api/donors/import','POST',{'csv':csv,'action':'preview'});self.assertEqual(code,200,r);self.assertEqual(r['preview'][0]['newAllowances'],0)
  self.assertEqual(self.call(a,'/api/donors/import','POST',{'csv':csv,'action':'import'})[0],200)
  d=self.call(a,'/api/donors?id='+did)[1]['donor'];self.assertEqual(d['cumulativeDonation'],12000);self.assertEqual(d['qualifyingDonations'],2)
  # A newly created donor's administrator-added payment grants its normal allowance.
  d=self.call(a,'/api/donors','POST',{'englishName':'Total Only','email':'total-only@example.com'})[1]['donor'];rid=str(uuid.uuid4());did=d['id']
  code,r=self.call(a,'/api/donors/donations','POST',{'donorId':did,'entryId':rid,'donationAmount':'5000','donationDate':'2026-12-06','revision':d['revision']});self.assertEqual(code,200,r);self.assertTrue(r['donor']['benefitEligible'])
  code,r=self.call(a,'/api/donors/donations','PATCH',{'donorId':did,'entryId':rid,'operationId':str(uuid.uuid4()),'donationAmount':'10000','revision':r['donor']['revision']});self.assertEqual(code,200,r);self.assertEqual(r['donor']['qualifyingDonations'],2);self.assertEqual(r['donor']['cumulativeDonation'],10000)
if __name__=='__main__':unittest.main(defaultTest=['LatestDonationTests.test_policy','LatestDonationTests.test_new_donations_follow_existing_rules'],verbosity=2)
