"""Isolated JVM/SQLite regression tests for the three donor workflows."""
from integration import SystemTests, PASSWORD
import uuid,unittest

class DonorLogicTests(SystemTests):
 def test_donor_logic(self):
  admin=self.client()
  self.assertEqual(self.call(admin,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0],200)
  cfg=self.call(admin,'/api/config?admin=1')[1];config=cfg['draft']
  for c in ['gift66e7d1f75cda4ddd93ef092ecfa59178','gifta94a1d5bd0014b7fa00ebe992bf7016c']:
   config['categories'].append({'id':c,'enabled':True,'icon':'♪','cover':'','order':10});config['fields'][c]=[]
  self.assertEqual(self.call(admin,'/api/config','POST',{'config':config,'revision':cfg['revision'],'action':'publish'})[0],200)
  def imp(email,amount,date,kind=None,apply=True):
   csv='姓名,郵箱,本次捐款金額（HKD）,捐款日期'+(',捐款類型' if kind is not None else '')+'\n'
   csv+=f'Test Donor,{email},{amount},{date}'+(','+kind if kind is not None else '')+'\n'
   st,res=self.call(admin,'/api/donors/import','POST',{'action':'import' if apply else 'preview','csv':csv});self.assertEqual(st,200,res);return res
  def login(email):
   donors=self.call(admin,'/api/donors?search='+email)[1]['donors'];d=next(d for d in donors if d['email']==email)
   st,creds=self.call(admin,'/api/accounts','POST',{'donorId':d['id']});self.assertEqual(st,200,creds)
   user=self.client();self.assertEqual(self.call(user,'/api/auth/login','POST',creds)[0],200);return user,d['id']
  def profile(user):return self.call(user,'/api/profile')[1]['donor']
  def forfeit(user,c):
   a=profile(user)['entitlements'][c]['remaining']
   st,r=self.call(user,'/api/rewards/forfeit','POST',{'requestId':str(uuid.uuid4()),'category':c,'quantity':a,'all':True});self.assertEqual(st,200,r)
  # All donors may be imported and sign in, including those below the threshold.
  self.assertEqual(imp('small@example.com',2499,'2026-12-01')['added'],1)
  small,sid=login('small@example.com');self.assertFalse(profile(small)['benefitEligible'])
  self.assertEqual(profile(small)['benefitLogic'],1)
  # Independent, published concerts can allocate tickets to below-threshold donors.
  eid=str(uuid.uuid4());event={'id':eid,'revision':0,'title':'測試音樂會','titleEn':'Test concert','description':'','descriptionEn':'','venue':'Test hall','eventDate':'2027-01-17T15:30','cover':'/assets/test.png','published':True,'tiers':[{'min':'0','max':'','tickets':2}]}
  st,res=self.call(admin,'/api/concerts','POST',event);self.assertEqual(st,200,res)
  self.assertEqual(self.call(small,'/api/concerts')[1]['events'][0]['allowance']['remaining'],2)
  st,res=self.call(small,'/api/concert-responses','POST',{'id':str(uuid.uuid4()),'eventId':eid,'kind':'redeem','quantity':1,'note':''});self.assertEqual(st,201,res)
  # Two smaller non-monthly donations do not unlock core gifts; manual gifts remain independent.
  imp('small@example.com',2501,'2026-12-02');d=profile(small);self.assertEqual(d['cumulativeDonation'],5000);self.assertFalse(d['benefitEligible'])
  self.assertEqual(d['qualifyingDonations'],0)
  self.assertEqual(d['entitlements']['tree']['remaining'],0)
  st,r=self.call(admin,'/api/donors/gift-allowance','POST',{'donorId':sid,'revision':d['revision'],'total':2});self.assertEqual(st,200,r)
  self.assertEqual(profile(small)['entitlements']['gifta94a1d5bd0014b7fa00ebe992bf7016c']['remaining'],2)
  card={'requestId':str(uuid.uuid4()),'category':'card','fields':{'color':'Forest green','personalised':'No','message':'','address':'Test address'}}
  self.assertEqual(self.call(small,'/api/requests','POST',card)[0],409)
  self.assertEqual(self.call(small,'/api/donors','PATCH',dict(d,donorType='monthly'))[0],403)
  # Corrections edit the original qualifying payment, never count the audit delta as another gift.
  entries=self.call(admin,'/api/donors/donations?id='+sid)[1]['entries'];entry=next(e for e in entries if e['delta_minor']==250100)
  body={'donorId':sid,'entryId':entry['id'],'operationId':str(uuid.uuid4()),'donationAmount':'5000','revision':profile(small)['revision']}
  self.assertEqual(self.call(small,'/api/donors/donations','PATCH',body)[0],403)
  st,r=self.call(admin,'/api/donors/donations','PATCH',body);self.assertEqual(st,200,r);self.assertTrue(r['donor']['benefitEligible']);self.assertEqual(r['donor']['qualifyingDonations'],1);self.assertEqual(r['donor']['cumulativeDonation'],7499)
  self.assertEqual(self.call(admin,'/api/donors/donations','PATCH',body)[0],200)
  self.assertEqual(profile(small)['qualifyingDonations'],1)
  # A stale correction cannot overwrite a newer admin change.
  stale=dict(body,operationId=str(uuid.uuid4()),donationAmount='6000');self.assertEqual(self.call(admin,'/api/donors/donations','PATCH',stale)[0],409)
  body.update(operationId=str(uuid.uuid4()),donationAmount='2501',revision=profile(small)['revision'])
  st,r=self.call(admin,'/api/donors/donations','PATCH',body);self.assertEqual(st,200,r);self.assertFalse(r['donor']['benefitEligible']);self.assertEqual(r['donor']['cumulativeDonation'],5000)
  self.assertEqual(self.call(admin,'/api/donors/donations?id='+sid)[1]['entries'][0]['source'],'admin-correction')
  # Monthly classification survives optional/blank type columns and cumulative threshold crossing.
  imp('monthly@example.com',2499,'2026-12-01','月捐');monthly,mid=login('monthly@example.com');self.assertEqual(profile(monthly)['donorType'],'monthly');self.assertFalse(profile(monthly)['benefitEligible'])
  preview=imp('monthly@example.com',2501,'2026-12-02',apply=False);self.assertEqual(preview['preview'][0]['newAllowances'],1)
  imp('monthly@example.com',2501,'2026-12-02');d=profile(monthly);self.assertTrue(d['benefitEligible']);self.assertEqual(d['qualifyingDonations'],1)
  # Both Yes and No are persisted, with time, and attached to this donor only.
  forfeit(monthly,'tree');forfeit(monthly,'airport');forfeit(monthly,'gift66e7d1f75cda4ddd93ef092ecfa59178')
  card['requestId']=str(uuid.uuid4());st,r=self.call(monthly,'/api/requests','POST',card);self.assertEqual(st,201,r)
  choices=profile(monthly)['benefitChoices'];self.assertEqual(len(choices),4);self.assertEqual(choices['card']['choice'],'yes');self.assertEqual(choices['tree']['choice'],'no');self.assertTrue(choices['tree']['savedAt'])
  self.assertEqual(profile(small)['benefitChoices'],{})
  imp('monthly@example.com',5000,'2026-12-03');self.assertEqual(profile(monthly)['benefitChoices'],choices)
  # Restarts must preserve donor type, corrections, ticket history and saved choices.
  self.stop();self.start();self.assertEqual(profile(monthly)['benefitChoices'],choices);self.assertEqual(profile(monthly)['donorType'],'monthly');self.assertFalse(profile(small)['benefitEligible'])
  # Admin can add a genuinely new donation without mistaking it for a total snapshot.
  body={'donorId':sid,'entryId':str(uuid.uuid4()),'donationDate':'2026-12-04','donationAmount':'5000','revision':profile(small)['revision']}
  st,r=self.call(admin,'/api/donors/donations','POST',body);self.assertEqual(st,200,r);self.assertEqual(r['donor']['cumulativeDonation'],10000);self.assertEqual(r['donor']['qualifyingDonations'],1)
  self.assertEqual(self.call(admin,'/api/donors/donations','POST',body)[0],200)

if __name__=='__main__':unittest.main(defaultTest='DonorLogicTests.test_donor_logic')
