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
   for category in ['tree','airport','card']:self.assertEqual(d['entitlements'][category]['earned'],earned)
   # A retry neither increases money nor qualifying donation counts.
   self.assertEqual(self.call(admin,'/api/donors/import','POST',body)[1]['addedDonation'],0)
  self.assertEqual(earned,3)
  self.stop();self.start();d=self.call(user,'/api/profile')[1]['donor'];self.assertEqual(d['qualifyingDonations'],3);self.assertEqual(d['cumulativeDonation'],30001)
if __name__=='__main__':unittest.main(defaultTest='SingleDonationTests.test_single')
