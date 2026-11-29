import unittest,uuid,urllib.request,urllib.error
from integration import SystemTests,PASSWORD
class LoginPortalTests(SystemTests):
 def test_role_specific_entries(self):
  a=self.client();u=self.client()
  def sign(client,email,password,portal):return self.call(client,'/api/auth/login','POST',{'email':email,'password':password,'portal':portal})
  # Correct password at the wrong entrance must not create a session.
  self.assertEqual(sign(a,'admin@example.com',PASSWORD,'donor')[0],403)
  self.assertIsNone(self.call(a,'/api/auth/me')[1]['user'])
  self.assertEqual(sign(a,'admin@example.com',PASSWORD,'admin')[0],200)
  d=self.call(a,'/api/donors','POST',{'englishName':'Role Test','email':'role-test@example.com'})[1]['donor'];creds=self.call(a,'/api/accounts','POST',{'donorId':d['id']})[1]
  self.assertEqual(sign(u,creds['email'],creds['password'],'admin')[0],403)
  self.assertIsNone(self.call(u,'/api/auth/me')[1]['user'])
  self.assertEqual(sign(u,creds['email'],creds['password'],'donor')[0],200)
  self.assertEqual(self.call(u,'/api/profile')[1]['donor']['email'],creds['email'])
  self.assertEqual(self.call(u,'/api/config?admin=1')[0],403)
  # Existing donor sessions see the admin sign-in form instead of a JSON error or admin page.
  with u.open(self.base+'/admin') as r:
   self.assertIn('/signin?return_to=',r.url);html=r.read().decode();self.assertIn('function loginPortal()',html)
  with a.open(self.base+'/signin') as r:self.assertEqual(r.url,self.base+'/signin')
  with a.open(self.base+'/signin?return_to=%2Fadmin') as r:self.assertEqual(r.url,self.base+'/admin')
  with u.open(self.base+'/signin?return_to=%2Fadmin') as r:self.assertIn('/signin?',r.url)
  # Invalid credentials remain generic, and invalid portal values do not create sessions.
  fresh=self.client();self.assertEqual(sign(fresh,creds['email'],'wrong-password','admin')[0],401)
  self.assertEqual(sign(fresh,creds['email'],creds['password'],'other')[0],400)
  self.assertIsNone(self.call(fresh,'/api/auth/me')[1]['user'])
if __name__=='__main__':unittest.main(defaultTest='LoginPortalTests.test_role_specific_entries',verbosity=2)
