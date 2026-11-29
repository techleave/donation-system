from integration import SystemTests,PASSWORD
import unittest,uuid
class AddressTests(SystemTests):
 def test_addresses(self):
  admin=self.client();user=self.client();other=self.client()
  self.assertEqual(self.call(admin,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  def add(email,address,client):
   st,res=self.call(admin,'/api/donors','POST',{'englishName':'Address Tester','chineseName':'','email':email,'phone':'12345678','prefix':'','address':address});self.assertEqual(st,201,res);d=res['donor']
   for total in [5000,10000,15000,20000]:
    st,res=self.call(admin,'/api/donors/donations','POST',{'donorId':d['id'],'entryId':str(uuid.uuid4()),'revision':d['revision'],'cumulativeDonation':total,'donationDate':'2026-11-29'});self.assertEqual(st,200,res);d=res['donor']
   creds=self.call(admin,'/api/accounts','POST',{'donorId':d['id']})[1];self.assertEqual(self.call(client,'/api/auth/login','POST',creds)[0],200);return d['id']
  did=add('address@example.com','Original address A',user)
  cfg=self.call(admin,'/api/config?admin=1')[1];config=cfg['draft'];config['fields']['card']=[];config['items']=[i for i in config['items'] if i['category']!='card'];config['fields']['tree']=[{'key':'shippingAddress','type':'textarea','required':True,'label':{'zh':'郵寄地址','en':'Delivery address'}}]
  self.assertEqual(self.call(admin,'/api/config','POST',{'config':config,'revision':cfg['revision'],'action':'publish'})[0],200)
  def req(address,action='',baseline='',category='card',quantity='1'):
   return {'requestId':str(uuid.uuid4()),'category':category,'fields':{'address':address} if category=='card' else {'shippingAddress':address,'leaves':quantity},'addressAction':action,'addressBaseline':baseline}
  b=req('Additional address B');self.assertEqual(self.call(user,'/api/requests','POST',b)[0],409)
  d=self.call(user,'/api/profile')[1]['donor'];self.assertEqual(d['address'],'Original address A');self.assertEqual(d['additionalAddresses'],[])
  b.update(addressAction='append',addressBaseline='Original address A');st,res=self.call(user,'/api/requests','POST',b);self.assertEqual(st,201,res);self.assertEqual(res['fields']['address']['value'],'Additional address B')
  self.assertEqual(res['donor']['address'],'Original address A');self.assertEqual([a['address'] for a in res['donor']['additionalAddresses']],['Additional address B'])
  self.assertEqual(self.call(user,'/api/requests','POST',b)[0],200)
  st,res=self.call(user,'/api/requests','POST',req('Primary address C','replace','Original address A','tree'));self.assertEqual(st,201,res);self.assertEqual(res['donor']['address'],'Primary address C')
  stale=req('Stale address Z','replace','Original address A');self.assertEqual(self.call(user,'/api/requests','POST',stale)[0],409)
  self.assertEqual(self.call(user,'/api/requests','POST',req('Primary address C',category='tree'))[0],201)
  # Saving the same additional address again never duplicates it.
  st,res=self.call(user,'/api/requests','POST',req('Additional address B','append','Primary address C','tree'));self.assertEqual(st,201,res);self.assertEqual(len(res['donor']['additionalAddresses']),1)
  # Exhausted entitlement must roll back any proposed profile change.
  self.assertEqual(self.call(user,'/api/requests','POST',req('Must not save','replace','Primary address C'))[0],409)
  d=self.call(user,'/api/profile')[1]['donor'];self.assertEqual(d['address'],'Primary address C')
  # Custom gifts with a delivery-address field use the same confirmation and storage.
  st,res=self.call(user,'/api/requests','POST',req('Tree address D','append','Primary address C','tree'));self.assertEqual(st,201,res);self.assertEqual(res['fields']['shippingAddress']['value'],'Tree address D')
  adminDonor=self.call(admin,'/api/donors?id='+did)[1]['donor'];self.assertEqual({a['address'] for a in adminDonor['additionalAddresses']},{'Additional address B','Tree address D'})
  otherId=add('empty-address@example.com','',other);st,res=self.call(other,'/api/requests','POST',req('First address'));self.assertEqual(st,201,res);self.assertEqual(res['donor']['address'],'First address');self.assertEqual(res['donor']['additionalAddresses'],[])
  self.assertEqual(self.call(other,'/api/donors?id='+did)[0],403)
  self.stop();self.start();d=self.call(user,'/api/profile')[1]['donor'];self.assertEqual(d['address'],'Primary address C');self.assertEqual(len(d['additionalAddresses']),2)
if __name__=='__main__':unittest.main(defaultTest='AddressTests.test_addresses')
