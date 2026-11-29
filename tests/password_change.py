from integration import SystemTests,PASSWORD
import unittest
class PasswordTests(SystemTests):
 def test_password_change(self):
  admin=self.client();alice=self.client();otherAlice=self.client();bob=self.client();anon=self.client()
  self.assertEqual(self.call(admin,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  def add(email,client):
   st,res=self.call(admin,'/api/donors','POST',{'prefix':'Ms','englishName':'Password Tester','chineseName':'','email':email,'phone':'12345678'});self.assertEqual(st,201,res);creds=self.call(admin,'/api/accounts','POST',{'donorId':res['donor']['id']})[1];self.assertEqual(self.call(client,'/api/auth/login','POST',creds)[0],200);return creds
  creds=add('password-alice@example.com',alice);bobCreds=add('password-bob@example.com',bob);self.assertEqual(self.call(otherAlice,'/api/auth/login','POST',creds)[0],200)
  before=self.call(alice,'/api/profile')[1]['donor'];new='new-test-password-29Nov!';body={'currentPassword':creds['password'],'newPassword':new,'confirmPassword':new,'donorId':self.call(bob,'/api/profile')[1]['donor']['id']}
  endpoint='/api/auth/password'
  self.assertEqual(self.call(anon,endpoint,'POST',body)[0],401)
  self.assertEqual(self.call(alice,endpoint,'POST',body,{'Origin':'https://untrusted.example'})[0],403)
  self.assertEqual(self.call(alice,endpoint,'POST',dict(body,currentPassword='wrong'))[0],400)
  self.assertEqual(self.call(alice,endpoint,'POST',dict(body,confirmPassword='different'))[0],400)
  self.assertEqual(self.call(alice,endpoint,'POST',dict(body,newPassword='short',confirmPassword='short'))[0],400)
  self.assertEqual(self.call(alice,endpoint,'POST',dict(body,newPassword=creds['password'],confirmPassword=creds['password']))[0],400)
  st,res=self.call(alice,endpoint,'POST',body);self.assertEqual(st,200,res);self.assertEqual(res,{'ok':True})
  self.assertIsNotNone(self.call(alice,'/api/auth/me')[1]['user']);self.assertIsNone(self.call(otherAlice,'/api/auth/me')[1]['user']);self.assertIsNotNone(self.call(bob,'/api/auth/me')[1]['user']);self.assertIsNotNone(self.call(admin,'/api/auth/me')[1]['user'])
  after=self.call(alice,'/api/profile')[1]['donor'];self.assertEqual(before,after)
  self.assertEqual(self.call(anon,'/api/auth/login','POST',creds)[0],401)
  self.assertEqual(self.call(anon,'/api/auth/login','POST',dict(creds,password=new))[0],200)
  self.assertEqual(self.call(self.client(),'/api/auth/login','POST',bobCreds)[0],200)
  self.stop();self.start();self.assertEqual(self.call(self.client(),'/api/auth/login','POST',dict(creds,password=new))[0],200)
if __name__=='__main__':unittest.main(defaultTest='PasswordTests.test_password_change')
