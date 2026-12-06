"""Isolated HTTP/SQLite checks for sponsor publication and private stable memberships."""
import unittest,uuid,re,concurrent.futures,base64
from integration import SystemTests,PASSWORD
class MembershipTests(SystemTests):
 def test_membership(self):
  a=self.client();u=self.client();v=self.client();guest=self.client();self.assertEqual(self.call(a,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  def donor(email,client):
   d=self.call(a,'/api/donors','POST',{'prefix':'Ms','englishName':'Member Test','email':email})[1]['donor'];creds=self.call(a,'/api/accounts','POST',{'donorId':d['id']})[1];self.call(client,'/api/auth/login','POST',creds);return d['id']
  uid=donor('member-u@example.com',u);vid=donor('member-v@example.com',v);before=self.call(u,'/api/profile')[1]['donor']
  self.assertEqual(self.call(guest,'/api/sponsors')[0],401);self.assertEqual(self.call(guest,'/api/membership')[0],401);self.assertEqual(self.call(guest,'/api/membership/qr')[0],401);self.assertEqual(self.call(a,'/api/membership')[0],403)
  self.assertEqual(self.call(u,'/api/sponsors?admin=1')[0],403)
  self.assertEqual(self.call(u,'/api/sponsors')[1]['sponsors'],[])
  p={'id':str(uuid.uuid4()),'revision':0,'name':'測試合作伙伴','nameEn':'Test Partner','logo':'/assets/hkicf-logo.svg','published':False,'order':1}
  code,r=self.call(a,'/api/sponsors','POST',p);self.assertEqual(code,200,r);p=r['sponsor'];self.assertEqual(self.call(u,'/api/sponsors')[1]['sponsors'],[])
  self.assertEqual(self.call(u,'/api/sponsors','POST',p)[0],403);self.assertEqual(self.call(a,'/api/sponsors','POST',{**p,'published':True,'logo':''})[0],400)
  self.assertEqual(self.call(u,'/api/membership?sponsorId='+p['id'])[0],404)
  code,r=self.call(a,'/api/sponsors','POST',{**p,'published':True});self.assertEqual(code,200,r);p=r['sponsor'];self.assertEqual(self.call(u,'/api/sponsors')[1]['sponsors'][0]['id'],p['id'])
  self.assertEqual(self.call(a,'/api/sponsors','POST',{**p,'revision':1})[0],409)
  with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:results=list(pool.map(lambda _:self.call(u,'/api/membership?sponsorId='+p['id']),range(4)))
  self.assertTrue(all(code==200 for code,_ in results));member=results[0][1];code=member['code'];self.assertRegex(code,r'^HKVC[0-9]{10}$');self.assertEqual({m['code'] for _,m in results},{code});self.assertEqual(member['name'],'Ms Member Test');self.assertEqual(member['sponsor']['id'],p['id'])
  self.assertNotEqual(self.call(v,'/api/membership')[1]['code'],code)
  self.assertEqual(self.call(u,'/api/membership?donorId='+vid)[0],403);self.assertEqual(self.call(v,'/api/membership/qr?donorId='+uid)[0],403)
  status,qr=self.call(u,'/api/membership/qr');self.assertEqual(status,200);self.assertTrue(qr.startswith(b'<svg'));self.assertEqual(self.call(u,'/api/membership/qr?sponsorId='+p['id'])[1],qr)
  # Optionally decode the actual SVG's exact module grid when the local scanner is available.
  try:import zxingcpp
  except ImportError:zxingcpp=None
  if zxingcpp:
   from PIL import Image,ImageDraw
   text=qr.decode();size=int(re.search(r'viewBox="0 0 (\d+)',text).group(1));img=Image.new('RGB',(size*10,size*10),'white');draw=ImageDraw.Draw(img)
   for x,y in re.findall(r'M(\d+),(\d+)h1v1h-1z',text):x=int(x)*10;y=int(y)*10;draw.rectangle((x,y,x+9,y+9),fill='black')
   self.assertEqual(zxingcpp.read_barcode(img).text,code)
  after=self.call(u,'/api/profile')[1]['donor'];self.assertEqual(after['membershipCode'],code);self.assertEqual(after['entitlements'],before['entitlements']);self.assertEqual(after['cumulativeDonation'],before['cumulativeDonation'])
  png=base64.b64decode('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aR7sAAAAASUVORK5CYII=')
  status,r=self.upload(u,'/api/donors/photo',{'id':uid,'revision':after['revision']},png);self.assertEqual(status,200,r);member2=self.call(u,'/api/membership')[1];self.assertEqual(member2['code'],code);self.assertTrue(member2['photoUrl']);self.assertEqual(self.call(u,member2['photoUrl'])[1],png)
  p2={**p,'id':str(uuid.uuid4()),'revision':0,'nameEn':'Second Partner','order':0};status,r=self.call(a,'/api/sponsors','POST',p2);self.assertEqual(status,200,r);p2=r['sponsor'];self.assertEqual(self.call(u,'/api/sponsors')[1]['sponsors'][0]['id'],p2['id']);self.assertEqual(self.call(u,'/api/membership?sponsorId='+p2['id'])[1]['code'],code)
  status,r=self.call(a,'/api/sponsors','POST',{**p,'published':False});self.assertEqual(status,200,r);self.assertEqual(self.call(u,'/api/membership?sponsorId='+p['id'])[0],404)
  self.assertEqual(self.call(a,'/api/sponsors','DELETE',{'id':p2['id'],'revision':p2['revision']})[0],200);self.assertEqual(self.call(u,'/api/sponsors')[1]['sponsors'],[]);self.assertEqual(self.call(u,'/api/membership')[1]['code'],code)
  self.stop();self.start();self.assertEqual(self.call(u,'/api/membership')[1]['code'],code);self.assertEqual(self.call(u,'/api/membership/qr')[1],qr)
if __name__=='__main__':unittest.main(defaultTest='MembershipTests.test_membership',verbosity=2)
