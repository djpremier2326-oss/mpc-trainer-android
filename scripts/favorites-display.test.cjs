const {test,before,after}=require('node:test'),assert=require('node:assert/strict');
const {chromium}=require('playwright'),fs=require('node:fs'),http=require('node:http'),path=require('node:path');let browser,server,origin;
before(async()=>{const root=path.resolve(process.env.PLANNER_ASSETS||'app/build/generated/plannerAssets');server=http.createServer((req,res)=>{try{const file=path.join(root,req.url);res.setHeader('Content-Type',file.endsWith('.js')?'text/javascript':file.endsWith('.css')?'text/css':file.endsWith('.svg')?'image/svg+xml':file.endsWith('.png')?'image/png':'text/html');res.end(fs.readFileSync(file))}catch{res.writeHead(404).end()}});await new Promise(r=>server.listen(0,'127.0.0.1',r));origin='http://127.0.0.1:'+server.address().port;browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH||'/usr/bin/chromium',headless:true,args:['--no-sandbox']})});
after(async()=>{await browser.close();await new Promise(r=>server.close(r))});
async function open(){const context=await browser.newContext({viewport:{width:393,height:851},timezoneId:'Europe/Moscow'});const page=await context.newPage(),errors=[];page.on('pageerror',e=>errors.push(e.message));await page.addInitScript(()=>{window.AndroidFiles={friendSchedule:()=>false,themeColors:()=>{},statusBarColor:()=>{},startupMetrics:()=>{},syncReminders:()=>true,notificationStatus:()=>'{"supported":true,"notifications":true,"exact":true}'}});await page.goto(origin+'/index.html');await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');return{page,context,errors}}
async function choose(page,id){await page.evaluate(id=>{renderThemePicker();document.querySelector('[data-theme-variant="'+id+'"]').click()},id)}


test('Existing favorite image files stored as Blob and data URL both display after reload',async()=>{const {page,context}=await open();try{await page.evaluate(async()=>{const c=document.createElement('canvas');c.width=80;c.height=60;c.getContext('2d').fillRect(0,0,80,60);const data=c.toDataURL(),blob=await new Promise(r=>c.toBlob(r));await wishPhoto('put','blob-photo',blob);await wishPhoto('put','string-photo',data);state.wishes=['blob-photo','string-photo'].map(id=>({id,title:'',why:'',done:false}));persist()});await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');await page.evaluate(()=>navigate(selected,'wishes'));await page.waitForFunction(()=>[...document.querySelectorAll('.wish-image img')].length===2&&[...document.querySelectorAll('.wish-image img')].every(i=>i.naturalWidth>0),null,{timeout:4000});await page.locator('[data-wish-open=blob-photo]').click();await page.waitForFunction(()=>document.querySelector('.wish-detail-image')?.naturalWidth>0)}finally{await context.close()}});

test('A mixed list of saved image formats loads beyond the visible screen and survives reentry',async()=>{const {page,context}=await open();try{await page.evaluate(async()=>{const c=document.createElement('canvas');c.width=80;c.height=60;c.getContext('2d').fillRect(0,0,80,60);const data=c.toDataURL(),blob=await new Promise(r=>c.toBlob(r));state.wishes=[];for(let i=0;i<20;i++){const id='format-'+i;await wishPhoto('put',id,i%2?blob:data);state.wishes.push({id,title:'',why:'',done:false})}persist();navigate(selected,'wishes')});await page.waitForFunction(()=>[...document.querySelectorAll('.wish-image img')].length===20&&[...document.querySelectorAll('.wish-image img')].every(i=>i.naturalWidth>0));await page.evaluate(()=>navigate(selected,'day'));await page.evaluate(()=>navigate(selected,'wishes'));await page.waitForFunction(()=>[...document.querySelectorAll('.wish-image img')].length===20&&[...document.querySelectorAll('.wish-image img')].every(i=>i.naturalWidth>0))}finally{await context.close()}});
test('An unavailable file does not stop the remaining favorite photos from rendering',async()=>{const {page,context}=await open();try{await page.evaluate(async()=>{const c=document.createElement('canvas');c.width=20;c.height=20;const data=c.toDataURL();await wishPhoto('put','valid',data);state.wishes=[{id:'missing',title:'',why:'',done:false},{id:'valid',title:'',why:'',done:false}];persist();navigate(selected,'wishes')});await page.waitForFunction(()=>document.querySelector('[data-wish-image=valid]')?.naturalWidth>0);await page.waitForFunction(()=>document.querySelector('[data-wish-open=missing] .wish-media-status')?.textContent==='Файл недоступен');assert.equal(await page.evaluate(()=>state.wishes.length),2)}finally{await context.close()}});

test('Legacy video data URLs play and missing video posters are built from the saved video',async()=>{const {page,context}=await open();try{await page.evaluate(async()=>{const c=document.createElement('canvas');c.width=80;c.height=60;const stream=c.captureStream(10),chunks=[],recorder=new MediaRecorder(stream,{mimeType:'video/webm'}),done=new Promise(r=>{recorder.ondataavailable=e=>chunks.push(e.data);recorder.onstop=r});recorder.start();c.getContext('2d').fillStyle='red';c.getContext('2d').fillRect(0,0,80,60);await new Promise(r=>setTimeout(r,250));recorder.stop();await done;stream.getTracks().forEach(t=>t.stop());const data=await wishAsDataUrl(new Blob(chunks,{type:'video/webm'}));await wishPhoto('put','legacy-video',data);state.wishes=[{id:'legacy-video',kind:'video',duration:1,title:'',why:'',done:false}];persist();navigate(selected,'wishes')});await page.waitForFunction(()=>document.querySelector('[data-wish-image=legacy-video]')?.naturalWidth>0);await page.locator('[data-wish-open=legacy-video]').click();await page.waitForFunction(()=>document.querySelector('#wish-detail video')?.readyState>=2);assert.equal(await page.evaluate(()=>state.wishes[0].id),'legacy-video')}finally{await context.close()}});
test('A favorite remains readable when saved data names a different existing media database',async()=>{const {page,context}=await open();try{await page.evaluate(async()=>{const c=document.createElement('canvas');c.width=30;c.height=30;const photo=c.toDataURL();await wishPhoto('put','kept-in-original',photo);state.wishes=[{id:'kept-in-original',title:'',why:'',done:false}];state.prefs.wishDatabase='dayplan-wishes-restored-test-other';persist()});await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');await page.evaluate(()=>navigate(selected,'wishes'));await page.waitForFunction(()=>document.querySelector('[data-wish-image=kept-in-original]')?.naturalWidth>0,null,{timeout:3000})}finally{await context.close()}});

test('Legacy import stages photos and video bytes in the database published with imported state',async()=>{const {page,context}=await open();try{const result=await page.evaluate(async()=>{
 state.prefs.wishDatabase='dayplan-wishes-restored-current';
 await wishPhoto('put','existing','keep-original');
 const data={...JSON.parse(JSON.stringify(state)),prefs:{},wishes:[{id:'import-photo',title:'Фото',why:'',done:false,photo:'data:image/jpeg;base64,YWJj'},{id:'import-video',title:'Видео',why:'',done:false,kind:'video',photo:'data:video/webm;base64,dmlkZW8='}]};
 await importWishPhotos(data);const previous=state;state=data;
 const photo=await wishPhoto('get',state.wishes[0].id),video=await wishPhoto('get',state.wishes[1].id);state=previous;
 return{photo,video:await video.text(),old:await wishPhoto('get','existing'),database:data.prefs.wishDatabase,current:state.prefs.wishDatabase};
 });assert.equal(result.photo,'data:image/jpeg;base64,YWJj');assert.equal(result.video,'video');assert.equal(result.old,'keep-original');assert.notEqual(result.database,result.current)}finally{await context.close()}});

test('An incomplete legacy import cannot change current files or partially publish imported rows',async()=>{const {page,context}=await open();try{assert.deepEqual(await page.evaluate(async()=>{
 await wishPhoto('put','kept','original');state.wishes=[{id:'kept',title:'',why:'',done:false}];persist();const current=JSON.stringify(state);
 const data={prefs:{wishDatabase:'wrong'},wishes:[{id:'inline',photo:'data:image/jpeg;base64,YWJj'},{id:'unavailable'}]},before=JSON.stringify(data);let failed=false;try{await importWishPhotos(data)}catch{failed=true}
 return{failed,unchanged:JSON.stringify(state)===current,importUnchanged:JSON.stringify(data)===before,file:await wishPhoto('get','kept')};
 }),{failed:true,unchanged:true,importUnchanged:true,file:'original'})}finally{await context.close()}});

test('Only a matching favorite ID is repaired and unrelated private database contents stay untouched',async()=>{const {page,context}=await open();try{assert.deepEqual(await page.evaluate(async()=>{
 state.prefs.wishDatabase='dayplan-wishes-restored-old';await wishPhoto('put','old-file','BYTES');
 const unrelated=await new Promise(r=>{const q=indexedDB.open('unrelated-private',1);q.onupgradeneeded=()=>q.result.createObjectStore('photos');q.onsuccess=()=>r(q.result)});await wishDatabaseOperation(unrelated,'put','not-a-favorite','SECRET');unrelated.close();
 state.prefs.wishDatabase='dayplan-wishes-restored-current';const repaired=await wishPhoto('get','old-file');const db=await wishPhotoDb();let copied;try{copied=await wishDatabaseOperation(db,'get','old-file')}finally{db.close()}
 const missing=await wishPhoto('get','not-a-favorite');return{repaired,copied,unrelated:missing===undefined,metadata:(state.wishes||[]).length};
 }),{repaired:'BYTES',copied:'BYTES',unrelated:true,metadata:0})}finally{await context.close()}});

test('A slow favorite completes beyond five seconds while later cards keep loading',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{
   const image=document.createElement('canvas').toDataURL();
   state.wishes=Array.from({length:6},(_,i)=>({id:'slow-'+i,title:'',why:'',done:false}));
   wishPhoto=async(_,id)=>{if(id!=='slow-5')await new Promise(r=>setTimeout(r,6400));return image};
   navigate(selected,'wishes');
  });
  await page.waitForFunction(()=>document.querySelector('[data-wish-image="slow-5"]').naturalWidth>0,null,{timeout:5000});
  await page.waitForFunction(()=>[...document.querySelectorAll('[data-wish-image]')].every(i=>i.naturalWidth>0),null,{timeout:12000});
  assert.equal(await page.locator('.wish-media-status').count(),0);
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('Unreadable active image uses another private copy and keeps original bytes',async()=>{
 const {page,context}=await open();
 try{
  await page.evaluate(async()=>{
   const image=document.createElement('canvas').toDataURL();
   await wishPhoto('put','bad',image);
   state.prefs.wishDatabase='dayplan-wishes-restored-new';
   await wishPhoto('put','bad',new Blob(['broken'],{type:'image/png'}));
   state.wishes=[{id:'bad',title:'',why:'',done:false}];persist();navigate(selected,'wishes');
  });
  await page.waitForFunction(()=>document.querySelector('[data-wish-image="bad"]').naturalWidth>0);
  await page.click('[data-recheck-wishes]');
  await page.waitForFunction(()=>document.querySelector('#wish-check-result').textContent.includes('Открылось 1 из 1'));
  await page.reload();
  assert.equal(await page.evaluate(async()=>{
   const db=await wishPhotoDb();
   try{return (await wishDatabaseOperation(db,'get','bad')).text()}finally{db.close()}
  }),'broken');
  assert.equal(await page.evaluate(async()=>String(await wishPhoto('get','bad')).startsWith('data:image/')),true);
 }finally{await context.close()}
});
