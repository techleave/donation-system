"""Real isolated ledger, category-specific automatic waivers, retries and audit visibility."""
import unittest,uuid,sqlite3
from pathlib import Path
from integration import SystemTests,PASSWORD
LEAF='gift66e7d1f75cda4ddd93ef092ecfa59178'
class WaiverHabitTests(SystemTests):
 def test_habits(self):
  a=self.client();u=self.client();self.assertEqual(self.call(a,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  c=self.call(a,'/api/config?admin=1')[1];cfg=c['draft'];cfg['categories'].append({'id':LEAF,'enabled':True,'order':4,'icon':'♪','cover':''});cfg['fields'][LEAF]=[];self.assertEqual(self.call(a,'/api/config','POST',{'config':cfg,'revision':c['revision'],'action':'publish'})[0],200)
  csv='姓名,郵箱,本次捐款金額,捐款日期\nHabit Test,habit@example.com,5000,2026-12-01'
  self.assertEqual(self.call(a,'/api/donors/import','POST',{'csv':csv,'action':'import'})[0],200);d=self.call(a,'/api/donors?search=habit@example.com')[1]['donors'][0];did=d['id'];self.call(u,'/api/auth/login','POST',self.call(a,'/api/accounts','POST',{'donorId':did})[1])
  profile=lambda:self.call(u,'/api/profile')[1]['donor']
  manual={}
  for cat in ['tree',LEAF]:
   manual[cat]=str(uuid.uuid4());self.assertEqual(self.call(u,'/api/rewards/forfeit','POST',{'requestId':manual[cat],'category':cat,'quantity':1,'all':True})[0],200)
  original=self.call(a,'/api/donors/forfeitures?id='+did)[1]['records'];choices=profile()['benefitChoices']
  def add(amount):
   body={'donorId':did,'entryId':str(uuid.uuid4()),'donationAmount':str(amount),'donationDate':'2026-12-06','revision':profile()['revision']};code,r=self.call(a,'/api/donors/donations','POST',body);self.assertEqual(code,200,r);return body
  body=add(5000);p=profile();self.assertEqual(p['cumulativeDonation'],10000);self.assertEqual(p['benefitChoices'],choices)
  for cat in ['tree',LEAF]:self.assertEqual(p['entitlements'][cat]['earned'],2);self.assertEqual(p['entitlements'][cat]['remaining'],0)
  self.assertEqual(p['entitlements']['airport']['remaining'],2);self.assertEqual(p['entitlements']['card']['remaining'],1)
  history=self.call(a,'/api/donors/forfeitures?id='+did)[1]['records'];auto=[r for r in history if r['automatic']];self.assertEqual(len(auto),2);self.assertEqual({r['category'] for r in auto},{'tree',LEAF});self.assertTrue(all(r['quantity']==1 and r['donationEntryId']==body['entryId'] and r['created_at'].endswith('Z') for r in auto));self.assertTrue(all(r in history for r in original))
  admin_rows=self.call(a,'/api/requests')[1]['requests'];user_rows=self.call(u,'/api/requests')[1]['requests'];rows=[r for r in admin_rows if r.get('automatic')];self.assertEqual(len(rows),2)
  for r in rows:
   self.assertEqual(r['preferenceId'],manual[r['category']]);self.assertEqual(r['status'],'forfeited');self.assertEqual(r['fields']['donationAmount']['value'],'5000.00');self.assertTrue(any(x['id']==r['id'] and x['automatic'] for x in user_rows))
  self.assertEqual(self.call(a,'/api/donors/donations','POST',body)[0],200);self.assertEqual(self.call(a,'/api/donors/forfeitures?id='+did)[1]['records'],history)
  # Editing the latest amount grants available allowances without applying the habit.
  correction={'donorId':did,'entryId':body['entryId'],'operationId':str(uuid.uuid4()),'donationAmount':'10000','revision':profile()['revision']};self.assertEqual(self.call(a,'/api/donors/donations','PATCH',correction)[0],200);self.assertEqual(profile()['entitlements']['tree']['remaining'],1)
  # New additions only decline the new allowances, leaving the earlier available one alone.
  add(5000);self.assertEqual(profile()['entitlements']['tree']['remaining'],1);self.assertEqual(profile()['entitlements']['airport']['remaining'],4)
  count=len(self.call(a,'/api/donors/forfeitures?id='+did)[1]['records']);add(2500);add(2500);self.assertEqual(len(self.call(a,'/api/donors/forfeitures?id='+did)[1]['records']),count);self.assertEqual(profile()['entitlements']['airport']['remaining'],4)
  # Spreadsheet additions follow the same habit, and duplicate imports do not create duplicate waivers.
  csv=csv.replace('2026-12-01','2026-12-07');self.assertEqual(self.call(a,'/api/donors/import','POST',{'csv':csv,'action':'import'})[0],200);n=len(self.call(a,'/api/donors/forfeitures?id='+did)[1]['records']);self.assertEqual(n,count+2);self.assertEqual(profile()['entitlements']['tree']['remaining'],1);self.assertEqual(self.call(a,'/api/donors/import','POST',{'csv':csv,'action':'import'})[0],200);self.assertEqual(len(self.call(a,'/api/donors/forfeitures?id='+did)[1]['records']),n)
  # A monthly threshold crossed with small payments also records its automatic waiver.
  d=profile();self.assertEqual(self.call(a,'/api/donors','PATCH',{**d,'donorType':'monthly'})[0],200);before=profile()['entitlements']['tree']['remaining'];add(2500);add(2500);self.assertEqual(profile()['entitlements']['tree']['remaining'],before)
  before=profile();records=self.call(a,'/api/donors/forfeitures?id='+did)[1]['records'];self.stop();self.start();self.assertEqual(profile(),before);self.assertEqual(self.call(a,'/api/donors/forfeitures?id='+did)[1]['records'],records)
  with sqlite3.connect(Path(self.temp.name)/'donate.sqlite') as db:
   count=db.execute('SELECT COUNT(*) FROM reward_automatic_waivers WHERE donation_entry_id=?',(body['entryId'],)).fetchone()[0];self.assertEqual(count,2)
  # Added audit links must not break the existing donor deletion operation.
  code,r=self.call(a,'/api/donors','DELETE',{'id':did,'revision':profile()['revision']});self.assertEqual(code,200,r)
if __name__=='__main__':unittest.main(defaultTest='WaiverHabitTests.test_habits',verbosity=2)
