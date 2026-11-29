from integration import SystemTests,PASSWORD
import unittest,base64
class ProfilePhotoTests(SystemTests):
 def test_photos_copy(self):
  admin=self.client();alice=self.client();bob=self.client();anon=self.client()
  self.assertEqual(self.call(admin,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  def add(email,client):
   st,res=self.call(admin,'/api/donors','POST',{'prefix':'Ms','englishName':'Test Donor','chineseName':'測試','email':email,'phone':'12345678','address':'Address A'});self.assertEqual(st,201,res)
   d=res['donor'];creds=self.call(admin,'/api/accounts','POST',{'donorId':d['id']})[1];self.assertEqual(self.call(client,'/api/auth/login','POST',creds)[0],200);return d
  a=add('photo-alice@example.com',alice);b=add('photo-bob@example.com',bob)
  png=base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aR7sAAAAASUVORK5CYII=')
  fields={'id':a['id'],'revision':a['revision']}
  self.assertEqual(self.upload(anon,'/api/donors/photo',fields,png)[0],401)
  self.assertEqual(self.upload(bob,'/api/donors/photo',fields,png)[0],403)
  self.assertEqual(self.upload(alice,'/api/covers',{},png)[0],403)
  st,res=self.upload(alice,'/api/donors/photo',fields,b'<svg onload="alert(1)"></svg>');self.assertEqual(st,400,res)
  st,res=self.upload(alice,'/api/donors/photo',fields,png);self.assertEqual(st,200,res);fresh=res['donor'];self.assertTrue(fresh['photoUrl']);self.assertEqual(fresh['entitlements'],a['entitlements']);self.assertEqual(fresh['address'],'Address A')
  self.assertEqual(self.call(alice,fresh['photoUrl'])[1],png);self.assertEqual(self.call(admin,fresh['photoUrl'])[1],png);self.assertEqual(self.call(bob,fresh['photoUrl'])[0],403);self.assertEqual(self.call(anon,fresh['photoUrl'])[0],403)
  self.assertEqual(self.upload(alice,'/api/donors/photo',fields,png)[0],409)
  st,res=self.upload(admin,'/api/donors/photo',{'id':a['id'],'revision':fresh['revision']},png);self.assertEqual(st,200,res);self.assertEqual(self.call(alice,'/api/profile')[1]['donor']['photoUrl'],res['donor']['photoUrl'])
  config=self.call(anon,'/api/config')[1]['config'];self.assertEqual(set(config['copy']['zh']),set(config['copy']['en']));self.assertEqual(config['copy']['zh']['loginButton'],'登入');self.assertEqual(config['copy']['en']['loginButton'],'Sign in');self.assertNotIn('demo',config['copy']['en']['loginPrompt'].lower());self.assertIn('HKICF Forest',config['copy']['en']['tree']);self.assertIn('捐款',config['copy']['zh']['brandSubtitle'])
  self.stop();self.start();d=self.call(alice,'/api/profile')[1]['donor'];self.assertEqual(self.call(alice,d['photoUrl'])[1],png);self.assertEqual(self.call(bob,d['photoUrl'])[0],403)
if __name__=='__main__':unittest.main(defaultTest='ProfilePhotoTests.test_photos_copy')
