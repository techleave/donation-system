"""Atomic confirmation, rolling correction accounting, permissions and invalid-input regressions."""
from integration import SystemTests,PASSWORD
import unittest,uuid,datetime,concurrent.futures
LEAF='gift66e7d1f75cda4ddd93ef092ecfa59178'
class AuditTests(SystemTests):
 def test_audit(self):
  a=self.client();u=self.client();v=self.client();anon=self.client();self.assertEqual(self.call(a,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  c=self.call(a,'/api/config?admin=1')[1];cfg=c['draft'];cfg['categories'].append({'id':LEAF,'enabled':True,'order':4,'icon':'✧','cover':''});cfg['fields'][LEAF]=[];self.assertEqual(self.call(a,'/api/config','POST',{'config':cfg,'revision':c['revision'],'action':'publish'})[0],200)
  d=self.call(a,'/api/donors','POST',{'englishName':'Audit Donor','email':'audit@example.com'})[1]['donor'];did=d['id'];self.call(a,'/api/donors','PATCH',{**d,'donorType':'monthly'})
  def profile():return self.call(u,'/api/profile')[1]['donor']
  def adminprofile():return self.call(a,'/api/donors?id='+did)[1]['donor']
  def add(amount,day=None):
   p=adminprofile();b={'donorId':did,'entryId':str(uuid.uuid4()),'donationAmount':amount,'donationDate':day or datetime.date.today().isoformat(),'revision':p['revision']};return self.call(a,'/api/donors/donations','POST',b),b
  (st,r),_=add(3000);self.assertEqual(st,200,r);(st,r),entry=add(3000);self.assertEqual(st,200,r)
  self.call(u,'/api/auth/login','POST',self.call(a,'/api/accounts','POST',{'donorId':did})[1]);self.assertEqual(profile()['qualifyingDonations'],1)
  def edit(amount):
   return self.call(a,'/api/donors/donations','PATCH',{'donorId':did,'entryId':entry['entryId'],'operationId':str(uuid.uuid4()),'donationAmount':amount,'revision':profile()['revision']})
  st,r=edit(5000);self.assertEqual(st,200,r);self.assertEqual(r['donor']['cumulativeDonation'],8000);self.assertEqual(r['donor']['qualifyingDonations'],1,'Monthly correction must not grant a second unit at 8,000')
  st,r=edit(7000);self.assertEqual(st,200,r);self.assertEqual(r['donor']['qualifyingDonations'],2)
  edit(3000);edit(7000);self.assertEqual(profile()['qualifyingDonations'],2,'Down/up edit must not reissue rights')
  future=(datetime.date.today()+datetime.timedelta(days=1)).isoformat();(st,r),_=add(5000,future);self.assertEqual(st,400,r);self.assertEqual(profile()['cumulativeDonation'],10000)
  item=next(x['id'] for x in cfg['items'] if x['category']=='airport' and x['enabled'])
  def selections():return [
   {'requestId':str(uuid.uuid4()),'category':'tree','choice':'yes','fields':{'leaves':'2'}},
   {'requestId':str(uuid.uuid4()),'category':'airport','choice':'yes','itemId':item,'fields':{'stQuantity':'2','stAccountName':'Audit ST'}},
   {'requestId':str(uuid.uuid4()),'category':'card','choice':'yes','fields':{'color':'Forest green','personalised':'No','message':'Audit','address':'Audit delivery address'}},
   {'requestId':str(uuid.uuid4()),'category':LEAF,'choice':'yes','fields':{'leafMode':'en','leafName':'Audit Name'}}]
  body={'operationId':str(uuid.uuid4()),'selections':selections()};body['selections'][-1]['fields']['leafName']='X'*39
  before=profile();st,r=self.call(u,'/api/benefits/confirm','POST',body);self.assertEqual(st,400,r);self.assertEqual(profile(),before,'A failed fourth choice must roll back the first three, address, revisions and allowances');self.assertEqual(self.call(a,'/api/requests')[1]['requests'],[])
  self.assertEqual(self.call(anon,'/api/benefits/confirm','POST',body)[0],401);self.assertEqual(self.call(a,'/api/benefits/confirm','POST',body)[0],403)
  partial={'operationId':str(uuid.uuid4()),'selections':selections()[:1]};self.assertEqual(self.call(u,'/api/benefits/confirm','POST',partial)[0],409)
  body['selections'][-1]['fields']['leafName']='Audit Name'
  with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool: responses=list(pool.map(lambda _:self.call(u,'/api/benefits/confirm','POST',body),range(2)))
  self.assertEqual([x[0] for x in responses],[200,200],responses);st,r=responses[0];self.assertTrue(all(r['donor']['entitlements'][cat]['remaining']==0 for cat in ['tree','airport','card',LEAF]));self.assertEqual(len(self.call(a,'/api/requests')[1]['requests']),4)
  self.assertEqual(self.call(u,'/api/benefits/confirm','POST',body)[0],200);self.assertEqual(len(self.call(a,'/api/requests')[1]['requests']),4)
  body['selections'][-1]['fields']['leafName']='Changed';self.assertEqual(self.call(u,'/api/benefits/confirm','POST',body)[0],409)
  # Another donor cannot replay a successful confirmation or view the original profile.
  d=self.call(a,'/api/donors','POST',{'englishName':'Other Audit','email':'other-audit@example.com'})[1]['donor'];self.call(v,'/api/auth/login','POST',self.call(a,'/api/accounts','POST',{'donorId':d['id']})[1]);self.assertEqual(self.call(v,'/api/benefits/confirm','POST',body)[0],409);self.assertEqual(self.call(v,'/api/donors?id='+did)[0],403)
  before=profile();self.stop();self.start();self.assertEqual(profile(),before)
if __name__=='__main__':unittest.main(defaultTest='AuditTests.test_audit',verbosity=2)
