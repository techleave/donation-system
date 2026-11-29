from integration import SystemTests,PASSWORD
import unittest,uuid
class SingleDonationTests(SystemTests):
 def test_single(self):
  admin=self.client();user=self.client()
  self.assertEqual(self.call(admin,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  st,res=self.call(admin,'/api/donors','POST',{'englishName':'Single Donation','chineseName':'','email':'single@example.com','phone':'12345678','prefix':''});self.assertEqual(st,201,res);did=res['donor']['id']
  credentials=self.call(admin,'/api/accounts','POST',{'donorId':did})[1];self.assertEqual(self.call(user,'/api/auth/login','POST',credentials)[0],200)
  total=0;earned=0
  for i,amount in enumerate([4999,1,5000,10000,2500,2500,5001],1):
   csv=f'姓名,郵箱,本次捐款金額（HKD）,捐款日期\nSingle Donation,single@example.com,{amount},2026-11-{i:02}\n'
   body={'action':'preview','csv':csv};st,res=self.call(admin,'/api/donors/import','POST',body);self.assertEqual(st,200,res);self.assertEqual(res['preview'][0]['newAllowances'],int(amount>=5000))
   body['action']='import';self.assertEqual(self.call(admin,'/api/donors/import','POST',body)[0],200)
   total+=amount;earned+=int(amount>=5000)
   d=self.call(user,'/api/profile')[1]['donor'];self.assertEqual(d['cumulativeDonation'],total);self.assertEqual(d['qualifyingDonations'],earned)
   for category in ['tree','airport']:self.assertEqual(d['entitlements'][category]['earned'],earned)
   self.assertEqual(d['entitlements']['card']['earned'],min(1,earned))
   self.assertEqual(res['preview'][0]['newCardAllowance'],int(amount>=5000 and earned==1))
   # A retry neither increases money nor qualifying donation counts.
   self.assertEqual(self.call(admin,'/api/donors/import','POST',body)[1]['addedDonation'],0)
  self.assertEqual(earned,3)
  self.stop();self.start();d=self.call(user,'/api/profile')[1]['donor'];self.assertEqual(d['qualifyingDonations'],3);self.assertEqual(d['cumulativeDonation'],30001)
  card={'requestId':str(uuid.uuid4()),'category':'card','fields':{'color':'Forest green','personalised':'No','message':'','address':'Test delivery address','quantity':'999'}}
  st,res=self.call(user,'/api/requests','POST',card);self.assertEqual(st,201,res);self.assertEqual(res['fields']['quantity']['value'],'1');self.assertEqual(res['donor']['entitlements']['card']['remaining'],0)
  self.assertEqual(self.call(user,'/api/requests','POST',card)[0],200)
  csv='姓名,郵箱,本次捐款金額（HKD）,捐款日期\nSingle Donation,single@example.com,10000,2026-11-08\n'
  st,res=self.call(admin,'/api/donors/import','POST',{'action':'import','csv':csv});self.assertEqual(st,200,res);self.assertEqual(res['preview'][0]['newCardAllowance'],0)
  d=self.call(user,'/api/profile')[1]['donor'];self.assertEqual(d['qualifyingDonations'],4);self.assertEqual(d['entitlements']['card']['earned'],1);self.assertEqual(d['entitlements']['card']['remaining'],0);self.assertEqual(d['entitlements']['tree']['earned'],4)
  self.assertEqual(self.call(user,'/api/requests','POST',dict(card,requestId=str(uuid.uuid4())))[0],409)
if __name__=='__main__':unittest.main(defaultTest='SingleDonationTests.test_single')
