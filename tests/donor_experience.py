"""Rolling monthly windows, explicit choices and editable/declinable pending applications."""
from integration import SystemTests,PASSWORD
import unittest,uuid,datetime,calendar
class DonorExperienceTests(SystemTests):
 def test_experience(self):
  a=self.client();u=self.client();v=self.client();self.assertEqual(self.call(a,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  def create(email,kind='monthly'):
   st,r=self.call(a,'/api/donors','POST',{'englishName':'Experience Donor','email':email});self.assertEqual(st,201,r);d=r['donor'];st,r=self.call(a,'/api/donors','PATCH',{**d,'donorType':kind});self.assertEqual(st,200,r);return r['donor']
  def add(did,amount,day):
   d=self.call(a,'/api/donors?id='+did)[1]['donor'];st,r=self.call(a,'/api/donors/donations','POST',{'donorId':did,'entryId':str(uuid.uuid4()),'donationAmount':amount,'donationDate':day,'revision':d['revision']});self.assertEqual(st,200,r);return r['donor']
  today=datetime.date.today();m=today.month-14;y=today.year
  while m<1:m+=12;y-=1
  old=datetime.date(y,m,min(today.day,calendar.monthrange(y,m)[1])).isoformat()
  d=create('window@example.com');did=d['id'];add(did,3000,old);d=add(did,2000,today.isoformat());self.assertEqual(d['qualifyingDonations'],0);self.assertEqual(d['entitlements']['tree']['remaining'],0)
  d=add(did,3000,today.isoformat());self.assertEqual(d['qualifyingDonations'],1)
  self.assertEqual(self.call(u,'/api/auth/login','POST',self.call(a,'/api/accounts','POST',{'donorId':did})[1])[0],200)
  self.assertEqual(self.call(u,'/api/rewards/forfeit','POST',{'requestId':str(uuid.uuid4()),'category':'tree','quantity':1,'all':True})[0],200)
  # New grant is not automatically waived. Previous No is only a saved preference.
  d=add(did,5000,today.isoformat());self.assertEqual(d['qualifyingDonations'],2);self.assertEqual(d['entitlements']['tree']['remaining'],1);self.assertEqual(d['benefitChoices']['tree']['choice'],'no')
  f=self.call(a,'/api/donors/forfeitures?id='+did)[1]['records'];self.assertEqual(len(f),1);self.assertFalse(f[0]['automatic'])
  # Certificate edit uses one reservation, keeps identity and timestamps, and syncs address.
  body={'requestId':str(uuid.uuid4()),'category':'card','fields':{'color':'Forest green','personalised':'No','message':'First','address':'First address'}}
  st,r=self.call(u,'/api/requests','POST',body);self.assertEqual(st,201,r);rid=r['id'];rows=self.call(u,'/api/requests')[1]['requests'];row=next(x for x in rows if x['id']==rid)
  st,r=self.call(u,'/api/requests','POST',{'requestId':str(uuid.uuid4()),'editRequestId':rid,'editRevision':row['revision'],'category':'card','fields':{**body['fields'],'message':'Changed','address':'New address'},'addressAction':'replace','addressBaseline':'First address'});self.assertEqual(st,200,r);self.assertEqual(r['id'],rid);self.assertEqual(r['donor']['address'],'New address');self.assertEqual(r['donor']['entitlements']['card']['used'],1)
  row2=next(x for x in self.call(a,'/api/requests')[1]['requests'] if x['id']==rid);self.assertEqual(row2['fields']['message']['value'],'Changed');self.assertEqual(row2['submitted_at'],row['submitted_at']);self.assertEqual(row2['revision'],row['revision']+1)
  self.assertIn('card',r['donor']['benefitTemplates'])
  stale={'requestId':str(uuid.uuid4()),'editRequestId':rid,'editRevision':row['revision'],'category':'card','fields':body['fields']};self.assertEqual(self.call(u,'/api/requests','POST',stale)[0],409)
  other=create('other-experience@example.com','one_off');self.call(v,'/api/auth/login','POST',self.call(a,'/api/accounts','POST',{'donorId':other['id']})[1]);self.assertEqual(self.call(v,'/api/requests','POST',stale)[0],403)
  # Pending decline consumes the reservation permanently, with a timestamp visible to the admin.
  st,r=self.call(u,'/api/requests','PATCH',{'id':rid,'status':'forfeited','revision':row2['revision']});self.assertEqual(st,200,r);self.assertEqual(r['donor']['entitlements']['card']['remaining'],0);self.assertEqual(r['donor']['entitlements']['card']['used'],1)
  st,r=self.call(u,'/api/requests','PATCH',{'id':rid,'status':'forfeited'});self.assertEqual(st,200,r)
  rows=self.call(a,'/api/donors/forfeitures?id='+did)[1]['records'];self.assertEqual(len([x for x in rows if x['id']==rid]),1);self.assertTrue(next(x for x in rows if x['id']==rid)['created_at'].endswith('Z'))
  self.assertEqual(self.call(u,'/api/requests','POST',{**stale,'editRevision':row2['revision']})[0],409)
  # ST editable account name keeps the server-computed points and reserved quantity.
  cfg=self.call(a,'/api/config')[1]['config'];item=next(x['id'] for x in cfg['items'] if x['category']=='airport' and x['enabled'])
  st,r=self.call(u,'/api/requests','POST',{'requestId':str(uuid.uuid4()),'category':'airport','itemId':item,'fields':{'stAccountName':'My ST Name','stQuantity':'2'}});self.assertEqual(st,201,r);strow=next(x for x in self.call(u,'/api/requests')[1]['requests'] if x['id']==r['id'])
  st,r=self.call(u,'/api/requests','POST',{'requestId':str(uuid.uuid4()),'editRequestId':strow['id'],'editRevision':strow['revision'],'category':'airport','itemId':item,'fields':{'stAccountName':'Correct ST Name','stQuantity':'2'}});self.assertEqual(st,200,r);self.assertEqual(r['fields']['stPoints']['value'],'2000');self.assertEqual(r['donor']['entitlements']['airport']['used'],2)
  self.assertEqual(self.call(u,'/api/requests','PATCH',{'id':strow['id'],'status':'forfeited'})[0],200)
  before=self.call(u,'/api/profile')[1]['donor'];self.stop();self.start();self.assertEqual(self.call(u,'/api/profile')[1]['donor'],before)
if __name__=='__main__':unittest.main(defaultTest='DonorExperienceTests.test_experience',verbosity=2)
