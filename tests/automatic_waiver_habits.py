"""Historical preferences remain saved; new allowances always need explicit confirmation."""
from integration import SystemTests,PASSWORD
import unittest,uuid,datetime
class WaiverHabitTests(SystemTests):
 def test_habits(self):
  a=self.client();u=self.client();self.call(a,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})
  d=self.call(a,'/api/donors','POST',{'englishName':'Preference Donor','email':'preference@example.com'})[1]['donor'];did=d['id']
  def add(amount):
   p=self.call(a,'/api/donors?id='+did)[1]['donor'];st,r=self.call(a,'/api/donors/donations','POST',{'donorId':did,'entryId':str(uuid.uuid4()),'donationAmount':amount,'donationDate':datetime.date.today().isoformat(),'revision':p['revision']});self.assertEqual(st,200,r);return r['donor']
  add(5000);self.call(u,'/api/auth/login','POST',self.call(a,'/api/accounts','POST',{'donorId':did})[1]);self.assertEqual(self.call(u,'/api/rewards/forfeit','POST',{'requestId':str(uuid.uuid4()),'category':'tree','quantity':1,'all':True})[0],200)
  original=self.call(a,'/api/donors/forfeitures?id='+did)[1]['records'];d=add(10000);self.assertEqual(d['entitlements']['tree']['remaining'],2);self.assertEqual(d['benefitChoices']['tree']['choice'],'no');self.assertEqual(self.call(a,'/api/donors/forfeitures?id='+did)[1]['records'],original)
  self.stop();self.start();self.assertEqual(self.call(u,'/api/profile')[1]['donor'],d)
if __name__=='__main__':unittest.main(defaultTest='WaiverHabitTests.test_habits',verbosity=2)
