const fs=require('fs'),vm=require('vm'),assert=require('assert');
const html=fs.readFileSync(require('path').join(__dirname,'../lib/portal.html'),'utf8');
const names=['rewardVisible','benefitEligible','monthlyChoice','pendingGuideCategories','benefitPolicyCopy','savedBenefitChoices','allowance','allowanceText','donationSummary','home','guideOrder','startGuide','advanceGuide','reward'];
const code=names.map(n=>html.split('\n').find(l=>l.startsWith('function '+n+'('))).join('\n');
const keys=['tree','airport','card','gift66e7d1f75cda4ddd93ef092ecfa59178'];
const c={ADMIN_MODE:false,GUIDED_CATEGORIES:keys,ownProfile:{benefitEligible:false,donorType:'one_off',entitlements:{}},ownProfileStatus:'ready',state:{lang:'zh',drafts:{}},config:{categories:[...keys,'ticket','gifta94a1d5bd0014b7fa00ebe992bf7016c'].map((id,order)=>({id,enabled:true,order})),items:[]},esc:x=>String(x??''),t:x=>x,sponsorPartners:()=>'',impactOverview:()=>'<section>impact</section>',concertLanding:()=>'<section>concert tickets</section>',isLeaf:x=>x===keys[3],leafAvailability:()=>'',concertNotice:'',concertExtra:'',guidePhase:'',guideCategory:'',guideSkip:'',guideError:'',forfeitId:null,preserve:()=>{},render:()=>{},loadTreeAdoptions:()=>{}};
vm.createContext(c);vm.runInContext(code,c);
const run=expr=>vm.runInContext(expr,c);
let view=run('home()');assert(view.includes('concert tickets'));assert(view.includes("nav('ticket')"));for(const k of keys)assert(!view.includes(`nav('${k}')`));assert(!view.includes('startGuide();render()'));
run('startGuide()');assert.equal(c.guidePhase,'');
c.state.view='card';assert(!run('reward()').includes('id="rewardForm"'));
c.ownProfile={benefitEligible:true,donorType:'monthly',entitlements:Object.fromEntries(keys.map(k=>[k,{earned:2,used:1,remaining:1}])),benefitChoices:Object.fromEntries(keys.map(k=>[k,{choice:k==='card'?'yes':'no'}]))};
view=run('home()');assert(view.includes('已儲存的權益選擇'));assert(!view.includes('startGuide();render()'));run('startGuide()');assert.equal(c.guidePhase,'');
delete c.ownProfile.benefitChoices.airport;assert.deepEqual(Array.from(run('pendingGuideCategories()')),['airport']);run('startGuide()');assert.equal(c.guidePhase,'intro');run('advanceGuide()');assert.equal(c.guideCategory,'airport');
c.ownProfile.donorType='one_off';assert.equal(run('pendingGuideCategories().length'),4);
c.state.lang='en';assert(run('benefitPolicyCopy()').includes('cannot be combined'));
console.log('Under-threshold visibility, direct-entry guard, monthly saved choices, partial progress and bilingual policy passed.');

// A new correction grant reopens monthly choices without deleting their historical records.
c.ownProfile.donorType='monthly';c.ownProfile.benefitGrantVersion=2;c.ownProfile.benefitChoices={tree:{choice:'no',grantVersion:1},airport:{choice:'yes',grantVersion:2}};
assert.equal(run("monthlyChoice('tree')"),null);assert.equal(run("monthlyChoice('airport').choice"),'yes');assert(run('pendingGuideCategories()').includes('tree'));
console.log('New grants reopen monthly choices while historical declines remain saved.');
