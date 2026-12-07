"""Isolated real-browser checks for guided choices, request editing, partners and mobile."""
from integration import SystemTests,PASSWORD
from playwright.sync_api import sync_playwright,expect
import uuid,datetime
T=SystemTests;T.setUpClass();t=T();errors=[]
try:
 a=t.client();assert t.call(a,'/api/auth/login','POST',{'email':'admin@example.com','password':PASSWORD})[0]==200
 c=t.call(a,'/api/config?admin=1')[1];cfg=c['draft'];leaf='gift66e7d1f75cda4ddd93ef092ecfa59178';cfg['categories'].append({'id':leaf,'enabled':True,'order':4,'icon':'✧','cover':''});cfg['fields'][leaf]=[];assert t.call(a,'/api/config','POST',{'config':cfg,'revision':c['revision'],'action':'publish'})[0]==200
 d=t.call(a,'/api/donors','POST',{'englishName':'VIP Preview','email':'vip-ui@example.com'})[1]['donor'];did=d['id'];assert t.call(a,'/api/donors/donations','POST',{'donorId':did,'entryId':str(uuid.uuid4()),'donationAmount':10000,'donationDate':datetime.date.today().isoformat(),'revision':d['revision']})[0]==200
 credentials=t.call(a,'/api/accounts','POST',{'donorId':did})[1]
 with sync_playwright() as p:
  b=p.chromium.launch(executable_path=__import__('os').environ.get('TEST_CHROMIUM','/tmp/chrome-for-test/chrome-headless-shell-linux64/chrome-headless-shell'),args=['--no-sandbox']);ctx=b.new_context(reduced_motion='reduce',viewport={'width':1440,'height':1050});tab=str(uuid.uuid4());ctx.add_init_script('sessionStorage.setItem("hkicf-session-tab-v1",'+__import__('json').dumps(tab)+');window.name="hkicf-window-ui";sessionStorage.setItem("hkicf-session-owner-v1",window.name)');assert ctx.request.post(t.base+'/api/auth/login',data=credentials,headers={'Origin':t.base,'X-Session-Tab':tab}).status==200
  page=ctx.new_page();page.set_default_timeout(10000);page.on('pageerror',lambda e:errors.append(str(e)));page.goto(t.base+'/');expect(page.locator('.guide-intro')).to_be_visible();page.locator('.guide-intro .primary').click()
  expect(page.locator('#tree-count')).to_have_value('2');page.locator('#rewardForm .primary').click();expect(page.locator('.st-total')).to_have_text('2,000ST 積分');page.locator('#rewardForm .primary').click();page.locator('#rewardForm .primary').click();page.locator('#st-account').fill('My ST Account');page.locator('#rewardForm .primary').click()
  expect(page.locator('#card-address')).to_be_visible();page.locator('#card-address').fill('Hong Kong delivery address');page.locator('#rewardForm .primary').click();page.locator('#leaf-name').fill('VIP Name');page.locator('#rewardForm .primary').click();expect(page.locator('.guide-review-list')).to_be_visible()
  assert t.call(a,'/api/requests')[1]['requests']==[], 'Choices must remain editable until final submission'
  page.locator('.guide-review .reward-waive').click();expect(page.locator('#leaf-name')).to_have_value('VIP Name');page.locator('#leaf-name').fill('VIP Revised');page.locator('#rewardForm .primary').click();page.screenshot(path='/tmp/donor-review-desktop.png')
  page.locator('.guide-review .primary').click();expect(page.locator('.guide-done')).to_be_visible();page.locator('.guide-done .primary').click();expect(page.locator('.request-edit-actions')).to_have_count(4)
  # Edit certificate without cancelling it or returning its allowance.
  card=page.locator('.item').filter(has=page.get_by_role('heading',name='專屬旋律感謝狀',exact=True));card.get_by_role('button',name='修改資料').click();expect(page.locator('#card-address')).to_have_value('Hong Kong delivery address');page.locator('#card-address').fill('Revised address');page.locator('#rewardForm .primary').click()
  # Changing address asks replace/add: inspect later if dialog appears.
  if page.locator('.address-choice-dialog').count(): page.locator('[data-address-action=replace]').click()
  expect(page.locator('.request-edit-actions')).to_have_count(4)
  card=page.locator('.item').filter(has=page.get_by_role('heading',name='專屬旋律感謝狀',exact=True));card.get_by_role('button',name='放棄權益').click();page.locator('.waiver-confirm').click();expect(page.locator('.request-edit-actions')).to_have_count(3)
  # All sponsors are display-only; member card lives in the support rail.
  page.get_by_role('button',name='禮遇首頁',exact=True).first.click();expect(page.locator('.sponsor-logo-tile')).to_have_count(6);assert page.locator('.sponsor-logo-tile button').count()==0;assert page.locator('.sponsor-logo-grid').evaluate('(e)=>getComputedStyle(e).gridTemplateColumns.split(" ").length')==6
  expect(page.locator('.support-membership')).to_be_visible();page.locator('.support-membership').click();expect(page.locator('#membership-dialog')).to_be_visible();page.locator('.membership-close').click()
  page.locator('.sponsor-section').scroll_into_view_if_needed();page.screenshot(path='/tmp/donor-partners-desktop.png');page.set_viewport_size({'width':390,'height':844});page.locator('.sponsor-section').scroll_into_view_if_needed();page.screenshot(path='/tmp/donor-partners-mobile.png');assert page.evaluate('document.documentElement.scrollWidth<=innerWidth')
  # A below-threshold donor still sees every core card and an explanatory status.
  small=t.call(a,'/api/donors','POST',{'englishName':'Small Donor','email':'small-ui@example.com'})[1]['donor'];assert t.call(a,'/api/donors/donations','POST',{'donorId':small['id'],'entryId':str(uuid.uuid4()),'donationAmount':4999,'donationDate':datetime.date.today().isoformat(),'revision':small['revision']})[0]==200
  creds=t.call(a,'/api/accounts','POST',{'donorId':small['id']})[1];ctx2=b.new_context(reduced_motion='reduce');tab2=str(uuid.uuid4());ctx2.add_init_script('sessionStorage.setItem("hkicf-session-tab-v1",'+__import__('json').dumps(tab2)+');window.name="hkicf-window-small";sessionStorage.setItem("hkicf-session-owner-v1",window.name)');assert ctx2.request.post(t.base+'/api/auth/login',data=creds,headers={'Origin':t.base,'X-Session-Tab':tab2}).status==200;pg=ctx2.new_page();pg.goto(t.base+'/');expect(pg.locator('.reward-tile')).to_have_count(5);expect(pg.locator('.reward-allowance').filter(has_text='未滿 HK$5,000')).to_have_count(4);assert pg.locator('.guide-dialog').count()==0
  # A later donation asks for Yes/No again and pre-fills the last ST account and leaf details.
  d=t.call(a,'/api/donors?id='+did)[1]['donor'];assert t.call(a,'/api/donors/donations','POST',{'donorId':did,'entryId':str(uuid.uuid4()),'donationAmount':5000,'donationDate':datetime.date.today().isoformat(),'revision':d['revision']})[0]==200
  page.set_viewport_size({'width':1440,'height':1050});page.reload();expect(page.locator('.guide-intro')).to_be_visible();page.locator('.guide-intro .primary').click();expect(page.locator('#tree-count')).to_have_value('1');page.locator('#rewardForm .primary').click();expect(page.locator('#st-account')).to_have_value('My ST Account');expect(page.locator('.preference-hint')).to_contain_text('上次選擇')
  page.locator('#rewardForm .reward-waive').click();page.locator('.waiver-confirm').click();expect(page.locator('#leaf-name')).to_have_value('VIP Revised');page.locator('.guide-step-footer button').click();expect(page.locator('#st-account')).to_have_value('My ST Account');page.locator('#rewardForm .primary').click();page.locator('#rewardForm .primary').click();expect(page.locator('.guide-review-list')).to_be_visible();assert len(t.call(a,'/api/requests')[1]['requests'])==4
  page.locator('.guide-review .primary').click();expect(page.locator('.guide-done')).to_be_visible()
  assert not errors,errors;b.close()
 print('PASS: mandatory four-benefit staged review, previous step, pending edit, QR rail, six-column display cards, below-threshold visibility and mobile width')
finally:T.tearDownClass()
