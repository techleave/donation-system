from integration import SystemTests,PASSWORD
import unittest,uuid,concurrent.futures,io,base64
from openpyxl import Workbook
class IncrementWaiverTests(SystemTests):
 def test_increment_waiver(self):
  admin=self.client();donor=self.client();self.assertEqual(self.call(admin,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  def upload(amount,date,action='import'):
   return self.call(admin,'/api/donors/import','POST',{'action':action,'csv':f'姓名,電話,郵箱,個人地址,本次捐款金額（HKD）,捐款日期\nTest Donor,12345678,increment@example.com,Test address,{amount},{date}\n'})
  self.assertEqual(upload(20000,'2026-11-01','preview')[1]['addedDonation'],20000)
  self.assertEqual(upload(20000,'2026-11-01')[0],200)
  d=self.call(admin,'/api/donors')[1]['donors'][0];did=d['id']
  creds=self.call(admin,'/api/accounts','POST',{'donorId':did})[1];self.assertEqual(self.call(donor,'/api/auth/login','POST',creds)[0],200)
  self.assertEqual(self.call(donor,'/api/profile')[1]['donor']['cumulativeDonation'],20000)
  self.assertEqual(upload(20000,'2026-11-01')[1]['addedDonation'],0)
  op={'requestId':str(uuid.uuid4()),'category':'tree','quantity':1,'all':True}
  st,res=self.call(donor,'/api/rewards/forfeit','POST',op);self.assertEqual(st,200,res)
  self.assertEqual(res['donor']['entitlements']['tree']['remaining'],0)
  self.assertEqual(res['donor']['entitlements']['airport']['remaining'],1)
  self.assertEqual(self.call(donor,'/api/rewards/forfeit','POST',op)[0],200)
  path='/api/donors/forfeitures?id='+did
  self.assertEqual(self.call(donor,path)[0],403)
  history=self.call(admin,path)[1]['records'];self.assertEqual(len(history),1);self.assertEqual(history[0]['quantity'],1);stamp=history[0]['created_at']
  self.assertEqual(upload(4999,'2026-11-02')[1]['addedDonation'],4999)
  d=self.call(donor,'/api/profile')[1]['donor'];self.assertEqual(d['cumulativeDonation'],24999);self.assertEqual(d['entitlements']['tree']['remaining'],0)
  self.assertEqual(upload(1,'2026-11-03')[1]['addedDonation'],1)
  d=self.call(donor,'/api/profile')[1]['donor'];self.assertEqual(d['cumulativeDonation'],25000);self.assertEqual(d['entitlements']['tree']['remaining'],0)
  # Donation arriving after confirmation was opened must not silently waive a stale quantity.
  stale={'requestId':str(uuid.uuid4()),'category':'airport','quantity':4,'all':True}
  self.assertEqual(self.call(donor,'/api/rewards/forfeit','POST',stale)[0],409)
  # Simultaneous duplicate uploads are applied once under the application lock.
  with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:results=list(pool.map(lambda _:upload(5000,'2026-11-04'),range(2)))
  self.assertTrue(all(x[0]==200 for x in results));self.assertEqual(sum(x[1]['addedDonation'] for x in results),5000)
  self.assertEqual(self.call(donor,'/api/profile')[1]['donor']['cumulativeDonation'],30000)
  # XLSX has the same additive semantics and repeat protection as CSV.
  w=Workbook();w.active.append(['姓名','郵箱','本次捐款金額（HKD）','捐款日期']);w.active.append(['Test Donor','increment@example.com',5000,'2026-11-05']);buf=io.BytesIO();w.save(buf)
  b={'action':'import','xlsx':base64.b64encode(buf.getvalue()).decode()}
  self.assertEqual(self.call(admin,'/api/donors/import','POST',b)[1]['addedDonation'],5000)
  self.assertEqual(self.call(admin,'/api/donors/import','POST',b)[1]['addedDonation'],0)
  # Admin-assigned gifts also waive all remaining allowances independently.
  manual='gifta94a1d5bd0014b7fa00ebe992bf7016c'
  cfg=self.call(admin,'/api/config?admin=1')[1];c=cfg['draft'];c['categories'].append({'id':manual,'enabled':True,'icon':'♪','order':10});c['fields'][manual]=[]
  self.assertEqual(self.call(admin,'/api/config','POST',{'config':c,'revision':cfg['revision'],'action':'publish'})[0],200)
  d=self.call(admin,'/api/donors?id='+did)[1]['donor']
  st,res=self.call(admin,'/api/donors/gift-allowance','POST',{'donorId':did,'total':3,'revision':d['revision']});self.assertEqual(st,200,res)
  st,res=self.call(donor,'/api/rewards/forfeit','POST',{'requestId':str(uuid.uuid4()),'category':manual,'quantity':3,'all':True});self.assertEqual(st,200,res)
  self.assertEqual(res['donor']['entitlements'][manual]['remaining'],0)
  self.assertEqual(len(self.call(admin,path)[1]['records']),2)
  self.stop();self.start()
  self.assertEqual([x for x in self.call(admin,path)[1]['records'] if x['category']=='tree'][0]['created_at'],stamp)
  d=self.call(donor,'/api/profile')[1]['donor'];self.assertEqual(d['cumulativeDonation'],35000);self.assertEqual(d['entitlements']['tree']['remaining'],2)
  self.assertEqual(upload(20000,'2026-11-01')[1]['addedDonation'],0)
if __name__=='__main__':unittest.main(defaultTest='IncrementWaiverTests.test_increment_waiver')
