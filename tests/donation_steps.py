"""Full HK$5,000 steps per payment or monthly cumulative total; no production data."""
import unittest,uuid,datetime
from integration import SystemTests,PASSWORD
class DonationStepTests(SystemTests):
 def test_steps(self):
  a=self.client();self.assertEqual(self.call(a,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  for monthly in [False,True]:
   email=('monthly' if monthly else 'single')+'-steps@example.com';u=self.client();total=0;earned=0;day=0
   for amount in [4999,1,4999,1,10000,9999,5000]:
    day+=1;csv=f'姓名,郵箱,本次捐款金額,捐款日期,捐款類型\nStep Donor,{email},{amount},2026-12-{day:02},{"monthly" if monthly else "one_off"}\n';body={'action':'preview','csv':csv}
    new_earned=(total+amount)//5000 if monthly else earned+amount//5000
    st,r=self.call(a,'/api/donors/import','POST',body);self.assertEqual(st,200,r);self.assertEqual(r['preview'][0]['newAllowances'],new_earned-earned)
    body['action']='import';self.assertEqual(self.call(a,'/api/donors/import','POST',body)[0],200)
    if day==1:
     d=self.call(a,'/api/donors?search='+email)[1]['donors'][0];did=d['id'];self.assertEqual(self.call(u,'/api/auth/login','POST',self.call(a,'/api/accounts','POST',{'donorId':did})[1])[0],200)
    total+=amount;earned=new_earned;d=self.call(u,'/api/profile')[1]['donor'];self.assertEqual(d['cumulativeDonation'],total);self.assertEqual(d['qualifyingDonations'],earned)
    for cat in ['tree','airport']:self.assertEqual(d['entitlements'][cat]['remaining'],earned)
    self.assertEqual(d['entitlements']['card']['earned'],min(1,earned));self.assertEqual(self.call(a,'/api/donors/import','POST',body)[1]['addedDonation'],0)
   # A new large payment grants two units; earlier category decline is retained as a preference without automatically declining new units.
   st,r=self.call(u,'/api/rewards/forfeit','POST',{'requestId':str(uuid.uuid4()),'category':'tree','quantity':earned,'all':True});self.assertEqual(st,200,r)
   p=self.call(u,'/api/profile')[1]['donor'];body={'donorId':did,'entryId':str(uuid.uuid4()),'donationAmount':'10000','donationDate':datetime.date.today().isoformat(),'revision':p['revision']}
   st,r=self.call(a,'/api/donors/donations','POST',body);self.assertEqual(st,200,r);self.assertEqual(r['donor']['qualifyingDonations'],earned+2);self.assertEqual(r['donor']['entitlements']['tree']['remaining'],2);self.assertEqual(r['donor']['entitlements']['airport']['remaining'],earned+2)
   records=self.call(a,'/api/donors/forfeitures?id='+did)[1]['records'];auto=[x for x in records if x['automatic']];self.assertEqual(len(auto),0)
   # Increasing that payment by another full step must not double-count the prior two steps.
   st,r=self.call(a,'/api/donors/donations','PATCH',{'donorId':did,'entryId':body['entryId'],'operationId':str(uuid.uuid4()),'donationAmount':'15000','revision':r['donor']['revision']});self.assertEqual(st,200,r);self.assertEqual(r['donor']['qualifyingDonations'],earned+3);self.assertEqual(r['donor']['entitlements']['tree']['remaining'],3)
   expected=r['donor'];self.stop();self.start();self.assertEqual(self.call(u,'/api/profile')[1]['donor'],expected)
  # New profiles starting with 10,000 get the same two units in preview and actual balance.
  csv='姓名,郵箱,本次捐款金額,捐款日期\nInitial Steps,initial-steps@example.com,10000,2026-12-01\n'
  st,r=self.call(a,'/api/donors/import','POST',{'action':'preview','csv':csv});self.assertEqual(st,200,r);self.assertEqual(r['preview'][0]['newAllowances'],2)
  self.assertEqual(self.call(a,'/api/donors/import','POST',{'action':'import','csv':csv})[0],200);d=self.call(a,'/api/donors?search=initial-steps')[1]['donors'][0];self.assertEqual(d['entitlements']['tree']['remaining'],2);self.assertEqual(d['entitlements']['airport']['remaining'],2);self.assertEqual(d['entitlements']['card']['remaining'],1)
if __name__=='__main__':unittest.main(defaultTest='DonationStepTests.test_steps',verbosity=2)
