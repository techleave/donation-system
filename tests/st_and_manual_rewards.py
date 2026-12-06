"""Isolated real HTTP/SQLite coverage of ST fulfilment, manual gifts and inclusive bands."""
import unittest,uuid
from integration import SystemTests,PASSWORD
G='gifta94a1d5bd0014b7fa00ebe992bf7016c'
OTHER='gift'+uuid.uuid4().hex
class StAndGiftTests(SystemTests):
 def test_workflow(self):
  admin=self.client();u=self.client();other=self.client();guest=self.client()
  self.assertEqual(self.call(admin,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  def donor(email,client):
   d=self.call(admin,'/api/donors','POST',{'englishName':'Isolated Test','email':email})[1]['donor'];credentials=self.call(admin,'/api/accounts','POST',{'donorId':d['id']})[1];self.assertEqual(self.call(client,'/api/auth/login','POST',credentials)[0],200);return d['id']
  did=donor('st-test@example.com',u);low=donor('low-gift@example.com',other)
  profile=lambda client=u:self.call(client,'/api/profile')[1]['donor']
  for _ in range(3):
   p=profile();code,res=self.call(admin,'/api/donors/donations','POST',{'donorId':did,'donationAmount':'5000','donationDate':'2026-12-06','revision':p['revision'],'entryId':str(uuid.uuid4())});self.assertEqual(code,200,res)
  cfg=self.call(admin,'/api/config?admin=1')[1];c=cfg['draft']
  for gid in [G,OTHER]:
   if not any(x['id']==gid for x in c['categories']):c['categories'].append({'id':gid,'enabled':True,'order':6,'icon':'✧','cover':''})
   c['fields'][gid]=[]
  self.assertEqual(self.call(admin,'/api/config','POST',{'config':c,'revision':cfg['revision'],'action':'publish'})[0],200)
  item=next(i for i in c['items'] if i['category']=='airport' and i['enabled'])
  request={'requestId':str(uuid.uuid4()),'category':'airport','itemId':item['id'],'fields':{'stQuantity':'3'}}
  self.assertEqual(self.call(u,'/api/requests','POST',request)[0],400)
  request['fields']['stAccountName']='   ';self.assertEqual(self.call(u,'/api/requests','POST',request)[0],400)
  request['fields']['stAccountName']='ST Account 123';request['fields']['stQuantity']='2';self.assertEqual(self.call(u,'/api/requests','POST',request)[0],409)
  self.assertEqual(profile()['entitlements']['airport']['remaining'],3)
  request['fields']['stQuantity']='3';code,result=self.call(u,'/api/requests','POST',request);self.assertEqual(code,201,result)
  self.assertEqual(result['fields']['stPoints']['value'],'3000');self.assertEqual(profile()['entitlements']['airport']['remaining'],0)
  self.assertEqual(self.call(u,'/api/requests','POST',request)[0],200)
  rid=request['requestId'];rows=self.call(admin,'/api/requests')[1]['requests'];r=next(r for r in rows if r['id']==rid)
  self.assertEqual(r['fields']['stAccountName']['value'],'ST Account 123')
  self.assertEqual(self.call(admin,'/api/requests','PATCH',{'id':rid,'status':'complete'})[0],409)
  pdf=b'%PDF-1.4\n1 0 obj<</Type/Catalog>>endobj\n%%EOF'
  fields={'requestId':rid,'revision':'0','reference':'ST-REF-123','note':'Transferred 3,000 ST Points'}
  self.assertEqual(self.upload(other,'/api/st-fulfilments',fields,pdf,'proof.pdf')[0],403)
  self.assertEqual(self.upload(admin,'/api/st-fulfilments',fields,b'bad','proof.pdf')[0],400)
  code,res=self.upload(admin,'/api/st-fulfilments',fields,pdf,'proof.pdf');self.assertEqual(code,200,res)
  url=res['fulfilments'][0]['receiptUrl'];self.assertEqual(self.call(u,url)[1],pdf);self.assertEqual(self.call(admin,url)[1],pdf)
  self.assertEqual(self.call(other,url)[0],403);self.assertEqual(self.call(guest,url)[0],401)
  self.assertEqual(self.call(other,'/api/st-fulfilments?requestId='+rid)[0],403)
  p=profile();st=p['stRedemptions'][0];self.assertEqual(st['status'],'complete');self.assertEqual(st['points'],3000);self.assertEqual(st['fulfilments'][0]['reference'],'ST-REF-123')
  self.assertEqual(p['entitlements']['airport']['redeemed'],3);self.assertEqual(p['entitlements']['airport']['remaining'],0)
  self.assertEqual(self.upload(admin,'/api/st-fulfilments',fields,pdf,'proof.pdf')[0],409)
  code,res=self.upload(admin,'/api/st-fulfilments',{**fields,'revision':'1','reference':'UPDATED'},pdf,'proof.pdf');self.assertEqual(code,200,res);self.assertEqual(len(res['fulfilments']),2)
  self.assertEqual(len(self.call(u,'/api/requests')[1]['requests'][0]['stFulfilments']),2)
  # An unqualified donor gets exactly the administrator's assigned quantities, not a donation multiple.
  self.assertFalse(profile(other)['benefitEligible'])
  for gid in [G,OTHER]:
   self.assertEqual(profile(other)['entitlements'][gid]['earned'],0)
   code,res=self.call(admin,'/api/donors/gift-allowance','POST',{'donorId':low,'category':gid,'total':2,'revision':profile(other)['revision']});self.assertEqual(code,200,res)
   self.assertEqual(profile(other)['entitlements'][gid]['remaining'],2)
  def gift():return self.call(other,'/api/requests','POST',{'requestId':str(uuid.uuid4()),'category':OTHER,'fields':{}})
  self.assertEqual(gift()[0],201);self.assertEqual(profile(other)['entitlements'][OTHER]['remaining'],1)
  self.assertEqual(self.call(admin,'/api/donors/gift-allowance','POST',{'donorId':low,'category':OTHER,'total':2,'revision':profile(other)['revision']})[0],200)
  self.assertEqual(profile(other)['entitlements'][OTHER]['remaining'],1)
  self.assertEqual(gift()[0],201);self.assertEqual(gift()[0],409)
  self.assertEqual(self.call(admin,'/api/donors/gift-allowance','POST',{'donorId':low,'category':'tree','total':99,'revision':profile(other)['revision']})[0],400)
  # Offline gifts cannot be redeemed; re-publishing does not reset historical use.
  def publish(enabled):
   cfg=self.call(admin,'/api/config?admin=1')[1];c=cfg['draft'];next(x for x in c['categories'] if x['id']==G)['enabled']=enabled
   self.assertEqual(self.call(admin,'/api/config','POST',{'config':c,'revision':cfg['revision'],'action':'publish'})[0],200)
  publish(False);self.assertEqual(self.call(other,'/api/requests','POST',{'requestId':str(uuid.uuid4()),'category':G,'fields':{}})[0],400);publish(True)
  # Inclusive ranges set by admin: a donor with zero donations can redeem tickets.
  event={'id':str(uuid.uuid4()),'revision':0,'title':'Inclusive Band','titleEn':'Inclusive Band','cover':'/assets/hkicf-logo.svg','venue':'HK','eventDate':'2026-12-20T20:00','published':True,'tiers':[{'min':'0','max':'6000','tickets':2}]}
  self.assertEqual(self.call(admin,'/api/concerts','POST',event)[0],200)
  self.assertEqual(self.call(other,'/api/concerts')[1]['events'][0]['allowance']['remaining'],2)
  self.assertEqual(self.call(other,'/api/concert-responses','POST',{'id':str(uuid.uuid4()),'eventId':event['id'],'kind':'redeem','quantity':2,'note':''})[0],201)
  self.stop();self.start();self.assertEqual(self.call(u,url)[1],pdf);self.assertEqual(profile()['stRedemptions'][0]['fulfilments'][0]['reference'],'UPDATED');self.assertEqual(profile(other)['entitlements'][OTHER]['remaining'],0)
if __name__=='__main__':unittest.main(defaultTest='StAndGiftTests.test_workflow',verbosity=2)
