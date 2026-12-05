"""Regression coverage for classification-only uploads and lifetime certificate previews."""
from integration import SystemTests,PASSWORD
import uuid,unittest
class DonorLogicEdgeTests(SystemTests):
 def admin(self):
  a=self.client();self.assertEqual(self.call(a,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200);return a
 def test_classification_only_upload(self):
  a=self.admin();plain='姓名,郵箱,本次捐款金額（HKD）,捐款日期\nType Test,type-edge@example.com,3000,2026-12-01\n'
  classified='姓名,郵箱,本次捐款金額（HKD）,捐款日期,捐款類型\nType Test,type-edge@example.com,3000,2026-12-01,monthly\n'
  self.assertEqual(self.call(a,'/api/donors/import','POST',{'action':'import','csv':plain})[0],200)
  st,p=self.call(a,'/api/donors/import','POST',{'action':'preview','csv':classified});self.assertEqual(st,200,p);self.assertEqual(p['addedDonation'],0,p)
  st,p=self.call(a,'/api/donors/import','POST',{'action':'import','csv':classified});self.assertEqual(st,200,p)
  donor=next(d for d in self.call(a,'/api/donors?search=type-edge')[1]['donors'] if d['email']=='type-edge@example.com');self.assertEqual(donor['cumulativeDonation'],3000);self.assertEqual(donor['donorType'],'monthly');self.assertFalse(donor['benefitEligible'])
  # Changing only the type value must also remain a non-monetary edit.
  st,p=self.call(a,'/api/donors/import','POST',{'action':'import','csv':classified.replace('monthly','one_off')});self.assertEqual(st,200,p);self.assertEqual(p['addedDonation'],0)
  # Genuine subsequent donation with a new date still adds money.
  body={'action':'import','csv':classified.replace('2026-12-01','2026-12-02')}
  st,r=self.call(a,'/api/donors/import','POST',body);self.assertEqual(st,200,r);self.assertEqual(r['addedDonation'],3000)
 def test_certificate_not_regranted_in_preview(self):
  a=self.admin();csv='姓名,郵箱,本次捐款金額（HKD）,捐款日期,捐款類型\nCap Test,cap-edge@example.com,5000,2026-12-01,monthly\n'
  self.assertEqual(self.call(a,'/api/donors/import','POST',{'action':'import','csv':csv})[0],200)
  donor=next(d for d in self.call(a,'/api/donors?search=cap-edge')[1]['donors'] if d['email']=='cap-edge@example.com');user=self.client();self.call(user,'/api/auth/login','POST',self.call(a,'/api/accounts','POST',{'donorId':donor['id']})[1])
  card={'requestId':str(uuid.uuid4()),'category':'card','fields':{'color':'Forest green','personalised':'No','message':'','address':'Test address'}}
  self.assertEqual(self.call(user,'/api/requests','POST',card)[0],201)
  d=self.call(user,'/api/profile')[1]['donor'];entry=self.call(a,'/api/donors/donations?id='+d['id'])[1]['entries'][0]
  correction={'donorId':d['id'],'entryId':entry['id'],'operationId':str(uuid.uuid4()),'revision':d['revision'],'donationAmount':'1000'}
  self.assertEqual(self.call(a,'/api/donors/donations','PATCH',correction)[0],200)
  st,p=self.call(a,'/api/donors/import','POST',{'action':'preview','csv':csv.replace('5000','4000').replace('2026-12-01','2026-12-02')});self.assertEqual(st,200,p);self.assertEqual(p['preview'][0]['newCardAllowance'],0,p)
if __name__=='__main__':
 unittest.main(defaultTest=['DonorLogicEdgeTests.test_classification_only_upload','DonorLogicEdgeTests.test_certificate_not_regranted_in_preview'])
