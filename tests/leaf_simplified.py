from integration import SystemTests,PASSWORD
import unittest,uuid
LEAF='gift66e7d1f75cda4ddd93ef092ecfa59178'
class LeafTests(SystemTests):
 def test_leaf(self):
  admin=self.client();donor=self.client()
  self.assertEqual(self.call(admin,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  config=self.call(admin,'/api/config?admin=1')[1];cfg=config['draft']
  cfg['categories'].append({'id':LEAF,'enabled':True,'icon':'♪','order':10});cfg['fields'][LEAF]=[]
  self.assertEqual(self.call(admin,'/api/config','POST',{'config':cfg,'revision':config['revision'],'action':'publish'})[0],200)
  st,res=self.call(admin,'/api/donors','POST',{'englishName':'Leaf Tester','chineseName':'','email':'leaf@example.com','phone':'12345678','prefix':''});self.assertEqual(st,201,res);d=res['donor'];did=d['id']
  for total in [5000,10000,15000,20000]:
   st,res=self.call(admin,'/api/donors/donations','POST',{'donorId':did,'entryId':str(uuid.uuid4()),'revision':d['revision'],'cumulativeDonation':total,'donationDate':'2026-11-29'});self.assertEqual(st,200,res);d=res['donor']
  creds=self.call(admin,'/api/accounts','POST',{'donorId':did})[1];self.assertEqual(self.call(donor,'/api/auth/login','POST',creds)[0],200)
  op={'requestId':str(uuid.uuid4()),'category':LEAF,'fields':{'leafMode':'en','leafName':'Pat Chan','leafQuantity':'1','leafLayout':'larger'}}
  st,res=self.call(donor,'/api/requests','POST',op);self.assertEqual(st,201,res)
  self.assertEqual(res['fields']['quantity']['value'],'4');self.assertIn('leafArrangement',res['fields']);self.assertNotIn('leafLayout',res['fields'])
  self.assertEqual(res['donor']['entitlements'][LEAF]['remaining'],0);self.assertEqual(res['donor']['entitlements']['tree']['remaining'],4)
  self.assertEqual(self.call(donor,'/api/requests','POST',op)[0],200)
  second=dict(op,requestId=str(uuid.uuid4()));self.assertEqual(self.call(donor,'/api/requests','POST',second)[0],409)
  st,res=self.call(donor,'/api/requests','PATCH',{'id':op['requestId'],'status':'cancelled'});self.assertEqual(st,200,res);self.assertEqual(res['donor']['entitlements'][LEAF]['remaining'],4)
  op={'requestId':str(uuid.uuid4()),'category':LEAF,'fields':{'leafMode':'en','leafName':'X'*39}};self.assertEqual(self.call(donor,'/api/requests','POST',op)[0],400)
  op['fields']={'leafMode':'zh','leafName':'陳'*14};self.assertEqual(self.call(donor,'/api/requests','POST',op)[0],201)
  self.assertEqual(self.call(admin,'/api/requests','PATCH',{'id':op['requestId'],'status':'rejected'})[0],200)
  waive={'requestId':str(uuid.uuid4()),'category':LEAF,'quantity':4,'all':True};self.assertEqual(self.call(donor,'/api/rewards/forfeit','POST',waive)[0],200)
  self.assertEqual(len(self.call(admin,'/api/donors/forfeitures?id='+did)[1]['records']),1)
  # Airport claims yield 1,000 ST Points each; waivers must never be counted as redeemed points.
  item=next(i for i in cfg['items'] if i['category']=='airport' and i['enabled'])
  fields={}
  for f in cfg['fields']['airport']:
   if f.get('required'):fields[f['key']]=(f.get('options') or [{'en':'test'}])[0]['en'] if f['type']=='select' else 'test'
  self.assertEqual(self.call(donor,'/api/rewards/forfeit','POST',{'requestId':str(uuid.uuid4()),'category':'airport','quantity':1,'all':False})[0],200)
  req={'requestId':str(uuid.uuid4()),'category':'airport','itemId':item['id'],'fields':{**fields,'stAccountName':'Leaf Test ST','stQuantity':'3'}}
  st,res=self.call(donor,'/api/requests','POST',req);self.assertEqual(st,201,res);self.assertEqual(res['donor']['entitlements']['airport']['redeemed'],0);self.assertEqual(res['fields']['quantity']['value'],'3');self.assertEqual(res['fields']['stPoints']['value'],'3000');self.assertEqual(res['donor']['entitlements']['airport']['remaining'],0)
  self.assertEqual(self.call(donor,'/api/requests','POST',req)[0],200)
  self.assertEqual(self.call(donor,'/api/requests','POST',dict(req,requestId=str(uuid.uuid4())))[0],409)
  self.assertEqual(self.upload(admin,'/api/st-fulfilments',{'requestId':req['requestId'],'revision':'0'},b'%PDF-1.4\n%%EOF',name='receipt.pdf')[0],200)
  d=self.call(donor,'/api/profile')[1]['donor'];self.assertEqual(d['entitlements']['airport']['redeemed'],3)
  d=self.call(donor,'/api/profile')[1]['donor'];self.assertEqual(d['entitlements']['airport']['redeemed'],3);self.assertEqual(d['entitlements']['airport']['remaining'],0)
  self.stop();self.start();self.assertEqual(self.call(donor,'/api/profile')[1]['donor']['entitlements']['airport']['redeemed'],3)
if __name__=='__main__':unittest.main(defaultTest='LeafTests.test_leaf')
