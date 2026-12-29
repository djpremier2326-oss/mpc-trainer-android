const {test,before,after}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs'),path=require('node:path'),http=require('node:http');
const {chromium}=require('playwright');
const root=path.resolve(process.env.PLANNER_ASSETS||'app/build/generated/plannerAssets');
let browser,server,origin;
before(async()=>{
 server=http.createServer((req,res)=>{
  const file=path.resolve(root,'.'+decodeURIComponent(req.url.split('?')[0]));
  if(!file.startsWith(root+path.sep)){res.writeHead(403).end();return}
  try{res.setHeader('Content-Type',({'.html':'text/html; charset=utf-8','.js':'text/javascript','.css':'text/css','.svg':'image/svg+xml'})[path.extname(file)]||'application/octet-stream');res.end(fs.readFileSync(file))}catch{res.writeHead(404).end()}
 });
 await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));origin=`http://127.0.0.1:${server.address().port}`;
 browser=await chromium.launch({executablePath:process.env.CHROMIUM_PATH||undefined,headless:true,args:['--no-sandbox']});
});
after(async()=>{await browser?.close();await new Promise(resolve=>server?.close(resolve))});
async function open(){
 const context=await browser.newContext({viewport:{width:393,height:851},isMobile:true,hasTouch:true,timezoneId:'Europe/Moscow'});
 const page=await context.newPage();page.setDefaultTimeout(8000);const errors=[];page.on('pageerror',e=>errors.push(e.message));
 await page.addInitScript(()=>{
  window.nativeColors=[];window.statusColors=[];
  window.AndroidFiles={friendSchedule:()=>false,statusBarColor:(color,dark)=>statusColors.push({color,dark}),themeColors:(bg,dark)=>nativeColors.push({bg,dark}),startupMetrics:()=>{},hideKeyboard:()=>{},syncReminders:()=>true,notificationStatus:()=>'{"supported":true,"notifications":true,"exact":true}'};
 });
 await page.goto(origin+'/index.html');await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');
 await page.evaluate(()=>window.onAndroidReady?.());assert.deepEqual(errors,[]);
 return {page,context,errors};
}
const palettes={ice:'#03192e',graphite:'#8d8d8d',rhythm:'#f7f6f1',violet:'#171126'};
for(const [variant,bg] of Object.entries(palettes)){
 test(`saved ${variant} theme boots directly into its own ready page`,async()=>{
  const {page,context,errors}=await open();
  try{
   await page.evaluate(variant=>{state.prefs.variant=variant;applyTheme();persist();render()},variant);
   await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');
   const boot=await page.evaluate(()=>({startup:window.__plannerStartupVariant,variant:document.body.dataset.variant,view:document.body.dataset.view,colors:nativeColors,overlays:document.querySelectorAll('#notes-media-viewer,#notes-media-sheet').length,visible:getComputedStyle(document.querySelector('main')).visibility}));
   assert.equal(boot.startup,variant);assert.equal(boot.variant,variant);assert.equal(boot.view,'day');assert.equal(boot.visible,'visible');assert.equal(boot.overlays,0);
   assert.ok(boot.colors.length>0);assert.ok(boot.colors.every(c=>c.bg===bg),JSON.stringify(boot.colors));
   assert.deepEqual(errors,[]);
  }finally{await context.close()}
 });
}
test('text notes and selected appearance survive relaunch',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();navigate(selected,'notes')});
  await page.locator('#note-add').tap();await page.locator('#note-title').fill('Не потерять');await page.locator('#note-rich').fill('Проверка сохранённой заметки');await page.locator('#note-save').tap();
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');
  const saved=await page.evaluate(()=>({variant:state.prefs.variant,title:state.notes[0].title,text:state.notes[0].text}));
  assert.deepEqual(saved,{variant:'violet',title:'Не потерять',text:'Проверка сохранённой заметки'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('resuming the page keeps its current editor and does not show media overlays',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>navigate(selected,'notes'));await page.locator('#note-add').tap();await page.locator('#note-rich').fill('Открытая запись');
  await page.evaluate(()=>{window.savedEditor=document.getElementById('note-rich');window.onPlannerResume();window.onPlannerResume()});
  await page.waitForTimeout(100);
  assert.equal(await page.evaluate(()=>document.getElementById('note-rich')===window.savedEditor),true);
  assert.equal(await page.locator('#note-rich').innerText(),'Открытая запись');assert.equal(await page.locator('#notes-media-viewer').count(),0);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('latest media folder menus and full-screen photo viewer survive relaunch',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>navigate(selected,'photos'));
  await page.locator('[data-media-new-folder]').tap();await page.locator('#media-folder-name').fill('Мои фото');await page.locator('[data-media-action="create-save"]').tap();
  await page.locator('[data-media-folder-menu]').tap();await page.locator('[data-media-action="folder-rename"]').tap();await page.locator('#media-folder-name').fill('Сохранённые фото');await page.locator('[data-media-action="folder-rename-save"]').tap();
  await page.locator('[data-media-folder-open]').tap();
  const original=await page.evaluate(()=>{const canvas=document.createElement('canvas');canvas.width=20;canvas.height=10;return canvas.toDataURL('image/png').split(',')[1]});
  const bytes=Buffer.from(original,'base64');
  await page.locator('#notes-media-picker').setInputFiles({name:'original.png',mimeType:'image/png',buffer:bytes});
  await page.locator('[data-media-preview]').waitFor({state:'visible'});await page.locator('[data-media-preview]').tap();
  await page.waitForFunction(()=>document.querySelector('.media-viewer-stage img')?.naturalWidth===20);
  await page.locator('[data-media-viewer-close]').tap();
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');await page.evaluate(()=>navigate(selected,'photos'));
  assert.match(await page.locator('[data-media-folder-open]').innerText(),/Сохранённые фото/);await page.locator('[data-media-folder-open]').tap();
  await page.locator('[data-media-preview]').waitFor({state:'visible'});await page.locator('[data-media-preview]').tap();await page.waitForFunction(()=>document.querySelector('.media-viewer-stage img')?.naturalWidth===20);
  const stored=await page.evaluate(async()=>{const item=(await mediaQuery(mediaFolderActive))[0];return {name:item.name,size:item.blob.size,type:item.type}});
  assert.deepEqual(stored,{name:'original.png',size:bytes.length,type:'image/png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('calendar top panel, shift cycles, colors, persistence and removal',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();state.iceMarks=state.iceMarks||{};state.iceMarks.days={'2026-11-09':'purple'};persist();navigate('2026-11-08','calendar')});
  assert.equal(await page.locator('.calendar-jump').isVisible(),false);
  assert.equal(await page.locator('.app-heading').isVisible(),false);
  await page.locator('#calendar-schedule-open').tap();
  await page.locator('[name=start]').fill('2026-11-08');
  await page.locator('[name=workColor]').fill('#12ab34');
  await page.locator('#calendar-schedule-form [type=submit]').tap();
  const label=d=>page.locator(`#cal-2026-11 .cal-cell[data-date="${d}"] .calendar-shift-label`).innerText();
  assert.equal(await label('2026-11-08'),'Смена');assert.equal(await label('2026-11-09'),'Смена');assert.equal(await page.evaluate(()=>dayColor('2026-11-09')),'purple');assert.notEqual(await page.locator('#cal-2026-11 [data-date="2026-11-09"]').evaluate(el=>getComputedStyle(el).backgroundColor),'rgb(18, 171, 52)');assert.equal(await label('2026-11-10'),'Вых.');assert.equal(await label('2026-11-07'),'Вых.');
  assert.equal(await page.locator('#cal-2026-11 [data-date="2026-11-08"]').evaluate(el=>getComputedStyle(el).backgroundColor),'rgb(18, 171, 52)');
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');await page.evaluate(()=>navigate('2026-11-08','calendar'));assert.equal(await label('2026-11-08'),'Смена');
  for(const mode of ['3/3','daynight','custom']){
   await page.locator('#calendar-schedule-open').tap();await page.locator('[name=pattern]').selectOption(mode);
   if(mode==='custom'){await page.locator('[name=work]').fill('4');await page.locator('[name=off]').fill('1')}
   await page.locator('#calendar-schedule-form [type=submit]').tap();
   assert.equal(await label('2026-11-09'),mode==='daynight'?'Ночь':'Смена');
   assert.equal(await label('2026-11-11'),mode==='custom'?'Смена':'Вых.');
  }
  await page.screenshot({path:'work/ui-evidence/calendar-2.3.105.png'});
  await page.locator('#calendar-schedule-open').tap();await page.locator('#calendar-schedule-remove').tap();assert.equal(await page.locator('.calendar-shift-label').count(),0);assert.equal(await page.evaluate(()=>state.iceMarks.days['2026-11-09']),'purple');
  await page.evaluate(()=>navigate('2027-04-05','calendar'));await page.locator('#calendar-today').tap();assert.equal(await page.evaluate(()=>selected),await page.evaluate(()=>iso()));
  await page.evaluate(()=>navigate(selected,'day'));assert.equal(await page.locator('#calendar-top-tools').isVisible(),false);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('flat calendar controls and status bar follow page background across themes',async()=>{
 const {page,context,errors}=await open();
 try{
  for(const variant of Object.keys(palettes)){
   await page.evaluate(v=>{state.prefs.variant=v;applyTheme();navigate(selected,'calendar')},variant);
   const chrome=await page.evaluate(()=>({height:document.getElementById('calendar-top-tools').getBoundingClientRect().height,top:getComputedStyle(document.getElementById('calendar-top-tools')).backgroundColor,page:getComputedStyle(document.getElementById('view')).backgroundColor,status:statusColors.at(-1)}));
   assert.ok(chrome.height<=52,JSON.stringify(chrome));assert.equal(chrome.top,'rgba(0, 0, 0, 0)');assert.match(chrome.status.color,/^#[0-9a-f]{6}$/);if(variant==='violet')assert.equal(chrome.status.color,'#e9ddf7');
   await page.evaluate(()=>navigate(selected,'events'));assert.match(await page.evaluate(()=>statusColors.at(-1).color),/^#[0-9a-f]{6}$/);
  }
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('home stays black; notes have flat controls with working search and actions',async()=>{
 const {page,context,errors}=await open();
 try{
  assert.equal(await page.evaluate(()=>statusColors.at(-1).color),'#000000');
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();navigate(selected,'notes')});
  assert.equal(await page.locator('.app-heading').isVisible(),false);
  assert.equal(await page.locator('.notes-tools').evaluate(el=>getComputedStyle(el).backgroundColor),'rgba(0, 0, 0, 0)');
  assert.ok(await page.locator('.notes-tools').evaluate(el=>el.getBoundingClientRect().height)<=60);
  assert.equal(await page.evaluate(()=>statusColors.at(-1).color),'#e9ddf7');
  await page.locator('#note-add').tap();await page.locator('#note-title').fill('Проверка поиска');await page.locator('#note-rich').fill('Запись на чёрной панели');await page.locator('#note-save').tap();await page.locator('#notes-back').tap();
  await page.locator('#notes-search').fill('Нет такой записи');assert.equal(await page.locator('[data-note-open]').count(),0);
  await page.locator('#notes-search').fill('Проверка поиска');assert.equal(await page.locator('[data-note-open]').count(),1);
  await page.locator('#notes-search').fill('');assert.equal(await page.locator('[data-media-new-folder]').isVisible(),false);
  await page.screenshot({path:'work/ui-evidence/notes-black-panel.png'});
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('scrolling content extends behind rounded bottom navigation in every theme',async()=>{
 const {page,context,errors}=await open();
 try{
  for(const variant of Object.keys(palettes)){
   for(const section of ['day','calendar','notes']){
    await page.evaluate(({variant,section})=>{state.prefs.variant=variant;applyTheme();navigate(selected,section)},{variant,section});
    await page.waitForTimeout(50);
    const bounds=await page.evaluate(()=>{
     const nav=document.querySelector('main>.tabs'),view=document.getElementById('view'),n=nav.getBoundingClientRect(),v=view.getBoundingClientRect();
     return {navBottom:n.bottom,viewBottom:v.bottom,navPosition:getComputedStyle(nav).position,cornerTag:document.elementFromPoint(n.left+1,n.top+1)?.closest('.tabs')!==null};
    });
    assert.equal(bounds.navPosition,'absolute');assert.ok(bounds.viewBottom>=bounds.navBottom-1,JSON.stringify(bounds));assert.equal(bounds.cornerTag,false);
   }
  }
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();navigate('2026-11-08','day')});
  await page.locator('.violet-event-paper').evaluate(el=>el.scrollTop=el.scrollHeight);
  const end=await page.evaluate(()=>{
   const nav=document.querySelector('.tabs').getBoundingClientRect(),paper=document.querySelector('.violet-event-paper'),track=document.querySelector('.violet-event-timeline').getBoundingClientRect();
   return {paperBottom:paper.getBoundingClientRect().bottom,navBottom:nav.bottom,trackBottom:track.bottom};
  });
  assert.ok(end.paperBottom>=end.navBottom-1);assert.ok(end.trackBottom>=end.navBottom-1);
  await page.screenshot({path:'work/ui-evidence/bottom-corners-fixed.png'});
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('workout uses the same compact header as calendar and notes; history and exercises work',async()=>{
 const {page,context,errors}=await open();
 try{
  for(const variant of Object.keys(palettes)){
   const heights=[];
   for(const section of ['calendar','notes','workout']){
    await page.evaluate(({variant,section})=>{state.prefs.variant=variant;applyTheme();navigate(selected,section)},{variant,section});
    heights.push(await page.locator(section==='calendar'?'#calendar-top-tools':section==='notes'?'.notes-tools':'.workout-heading').evaluate(el=>el.getBoundingClientRect().height));
   }
   assert.deepEqual(heights,[44,44,44]);
   assert.equal(await page.locator('.app-heading').isVisible(),false);
   assert.equal(await page.locator('.workout-heading').evaluate(el=>getComputedStyle(el).backgroundColor),'rgba(0, 0, 0, 0)');
   assert.match(await page.evaluate(()=>statusColors.at(-1).color),/^#[0-9a-f]{6}$/);
   assert.equal(await page.locator('.workout-heading h1').evaluate(el=>getComputedStyle(el).fontSize),'18px');
  }
  await page.locator('[data-workout-history]').tap();assert.equal(await page.locator('.workout-heading h1').innerText(),'История');await page.locator('[data-workout-back]').tap();
  await page.screenshot({path:'work/ui-evidence/workout-compact.png'});
  await page.locator('[data-workout-open]').first().tap();assert.equal(await page.locator('.workout-detail').isVisible(),true);
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('lavender status bar in all secondary sections; home and bottom navigation preserved',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();navigate(selected,'day')});
  const homeBefore=await page.screenshot();
  for(const section of ['calendar','notes','workout','events','savings','wishes','week','month']){
   await page.evaluate(section=>navigate(selected,section),section);
   await page.waitForTimeout(50);
   assert.deepEqual(await page.evaluate(()=>statusColors.at(-1)),{color:'#e9ddf7',dark:false},section);
   assert.equal(await page.locator('.tabs').evaluate(el=>getComputedStyle(el).backgroundColor),'rgb(0, 0, 0)');
  }
  await page.evaluate(()=>navigate(selected,'day'));
  assert.equal(await page.evaluate(()=>statusColors.at(-1).color),'#000000');
  await page.evaluate(()=>navigate(selected,'workout'));await page.screenshot({path:'work/ui-evidence/workout-flat.png'});
  await page.evaluate(()=>navigate(selected,'notes'));await page.screenshot({path:'work/ui-evidence/notes-flat.png'});
  await page.evaluate(()=>navigate(selected,'calendar'));await page.screenshot({path:'work/ui-evidence/calendar-flat.png'});
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('light header buttons and a smaller violet hero leave more timeline visible',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();navigate(selected,'calendar')});
  for(const section of ['calendar','notes','workout']){
   await page.evaluate(section=>navigate(selected,section),section);
   const buttons=page.locator(section==='calendar'?'#calendar-top-tools button':section==='notes'?'.notes-tools .btn':'.workout-heading button');
   for(const button of await buttons.all())assert.deepEqual(await button.evaluate(el=>({bg:getComputedStyle(el).backgroundColor,ink:getComputedStyle(el).color})),{bg:'rgb(251, 248, 255)',ink:'rgb(23, 19, 34)'});
  }
  await page.evaluate(()=>navigate(selected,'day'));
  assert.equal(await page.locator('.ice-hero').evaluate(el=>el.getBoundingClientRect().height),124);
  assert.ok(await page.locator('.violet-event-paper').evaluate(el=>el.getBoundingClientRect().height)>500);
  await page.screenshot({path:'work/ui-evidence/compact-home-111.png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('tap on empty timeline opens the same editor as plus and drag does not',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();navigate('2026-11-08','day')});
  const paper=page.locator('.violet-event-paper'),box=await paper.boundingBox(),x=box.x+box.width*.65,y=box.y+90;
  await page.touchscreen.tap(x,y);
  assert.equal(await page.locator('#violet-task-editor').isVisible(),true);
  const fromDouble=await page.locator('#violet-task-editor').innerText();await page.locator('#violet-editor-close').tap();await page.locator('#violet-add-task').tap();assert.equal(await page.locator('#violet-task-editor').innerText(),fromDouble);
  await page.locator('#violet-editor-close').tap();
  await page.evaluate(({x,y})=>{const el=document.elementFromPoint(x,y);el.dispatchEvent(new PointerEvent('pointerdown',{bubbles:true,pointerId:7,isPrimary:true,clientX:x,clientY:y}));el.dispatchEvent(new PointerEvent('pointermove',{bubbles:true,pointerId:7,isPrimary:true,clientX:x,clientY:y-60}));el.dispatchEvent(new PointerEvent('pointerup',{bubbles:true,pointerId:7,isPrimary:true,clientX:x,clientY:y-60}))},{x,y});
  assert.equal(await page.locator('#violet-task-editor').isVisible(),false);
  await page.touchscreen.tap(x,y);await page.locator('#violet-editor-text').fill('Создано касанием');await page.locator('#violet-editor-start').fill('10:00');await page.locator('#violet-editor-end').fill('10:30');await page.locator('#violet-editor-done').tap();
  assert.equal(await page.locator('.violet-event-card').filter({hasText:'Создано касанием'}).count(),1);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('brand silhouette and glow are present; leaving home has no intermediate animated layout',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();navigate(selected,'day')});
  const brand=await page.evaluate(()=>({logo:getComputedStyle(document.querySelector('.ice-tribute'),'::before').backgroundImage,plus:getComputedStyle(document.getElementById('violet-add-task')).boxShadow,menu:getComputedStyle(document.querySelector('.ice-compose')).boxShadow}));
  assert.ok(brand.logo.includes('swoosh.svg'));assert.equal(await page.evaluate(async()=>{const img=new Image();img.src='violet/swoosh.svg';await img.decode();return img.naturalWidth>0}),true);assert.notEqual(brand.plus,'none');assert.notEqual(brand.menu,'none');
  await page.screenshot({path:'work/ui-evidence/home-brand-112.png'});
  for(const section of ['notes','calendar','workout','events','savings']){
   await page.evaluate(()=>navigate(selected,'day'));
   const frames=await page.evaluate(async section=>{
    navigate(selected,section);const frames=[];
    for(let i=0;i<8;i++){await new Promise(requestAnimationFrame);const v=document.getElementById('view'),n=document.querySelector('.tabs'),b=v.getBoundingClientRect();frames.push({top:b.top,bottom:b.bottom,opacity:getComputedStyle(v).opacity,nav:n.getBoundingClientRect().top,animation:document.getAnimations().filter(a=>a.playState==='running').length,status:statusColors.at(-1).color})}
    return frames;
   },section);
   assert.ok(frames.every(f=>f.opacity==='1'&&f.animation===0&&f.status==='#e9ddf7'),JSON.stringify(frames));assert.ok(frames.every(f=>f.top===frames[0].top&&f.bottom===frames[0].bottom&&f.nav===frames[0].nav),JSON.stringify(frames));
  }
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('touch navigation leaves no focus rectangles; keyboard focus remains visible',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();state.prefs.mainMenu=['day','calendar','notes'];render()});
  for(const section of ['calendar','notes','day','calendar','day']){
   await page.locator(section==='day'?'.tabs [data-ice-action=today]':`.tabs [data-tab=${section}]`).tap();
   const focus=await page.evaluate(()=>{const el=document.activeElement,css=getComputedStyle(el);return {outline:css.outlineStyle,tap:css.webkitTapHighlightColor,mode:document.body.dataset.inputMode}});
   assert.equal(focus.outline,'none');assert.equal(focus.tap,'rgba(0, 0, 0, 0)');assert.equal(focus.mode,'pointer');
  }
  await page.keyboard.press('Tab');assert.equal(await page.evaluate(()=>document.body.dataset.inputMode),'keyboard');
  await page.locator('#violet-add-task').focus();assert.notEqual(await page.locator('#violet-add-task').evaluate(el=>getComputedStyle(el).outlineStyle),'none');
  await page.locator('.tabs [data-tab=calendar]').tap();assert.equal(await page.locator('.tabs [data-tab=calendar]').evaluate(el=>getComputedStyle(el).outlineStyle),'none');
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('favorites have no purple media edge and savings has no duplicate date',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();navigate(selected,'wishes')});
  const png=await page.evaluate(()=>{const c=document.createElement('canvas');c.width=60;c.height=80;c.getContext('2d').fillRect(0,0,60,80);return c.toDataURL().split(',')[1]});
  await page.locator('[data-wish-add]').first().tap();await page.locator('#wish-file').setInputFiles({name:'original.png',mimeType:'image/png',buffer:Buffer.from(png,'base64')});
  await page.waitForFunction(()=>!!wishDraftPhoto);await page.locator('#wish-save').tap();await page.waitForFunction(()=>document.querySelector('.wish-image img')?.naturalWidth>0);
  const card=await page.locator('.wish-card').first().evaluate(el=>({border:getComputedStyle(el).borderTopWidth,shadow:getComputedStyle(el).boxShadow,bg:getComputedStyle(el.querySelector('.wish-image')).backgroundColor}));
  assert.deepEqual(card,{border:'0px',shadow:'none',bg:'rgba(0, 0, 0, 0)'});
  await page.evaluate(()=>navigate(selected,'savings'));assert.equal(await page.locator('.app-heading').isVisible(),false);assert.equal(await page.evaluate(()=>statusColors.at(-1).color),'#e9ddf7');
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('button labels cannot be selected or copied; note editor remains selectable',async()=>{
 const {page,context,errors}=await open();
 try{
  const labels=await page.locator('.tabs button span').evaluateAll(els=>els.map(el=>({select:getComputedStyle(el).userSelect,animation:getComputedStyle(el).animationName,transition:getComputedStyle(el).transitionDuration})));
  assert.ok(labels.length>0);assert.ok(labels.every(x=>x.select==='none'&&x.animation==='none'&&x.transition==='0s'));
  assert.equal(await page.locator('.tabs button').first().evaluate(el=>{const e=new MouseEvent('contextmenu',{bubbles:true,cancelable:true});return el.dispatchEvent(e)}),false);
  await page.evaluate(()=>navigate(selected,'notes'));await page.locator('#note-add').tap();await page.locator('#note-rich').fill('Этот текст можно выделить');
  assert.notEqual(await page.locator('#note-rich').evaluate(el=>getComputedStyle(el).userSelect),'none');assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('first configured menu button is the startup section, even when Today is elsewhere',async()=>{
 const {page,context,errors}=await open();
 try{
  for(const first of ['calendar','notes','workout','savings','events','wishes','week','day']){
   await page.evaluate(()=>document.getElementById('main-menu-open').click());
   const menu=first==='day'?['day','calendar','notes']:[first,'day',first==='notes'?'calendar':'notes'];
   for(const [i,name] of ['menuFirst','menuSecond','menuThird'].entries())await page.locator(`#main-menu-form [name=${name}]`).selectOption(menu[i]);
   await page.locator('#main-menu-save').tap();
   await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');
   assert.equal(await page.evaluate(()=>tab),first);
   if(first==='calendar'){assert.equal(await page.locator('#calendar-top-tools').isVisible(),true);assert.equal(await page.locator('.calendar-jump').isVisible(),false);assert.equal(await page.locator('.calendar-hint').count(),0)}
   assert.deepEqual(await page.evaluate(()=>state.prefs.mainMenu),menu);
   const firstButton=await page.locator('.tabs button').first().evaluate(el=>({active:el.classList.contains('active'),current:el.getAttribute('aria-current')}));
   assert.equal(firstButton.active,true);assert.equal(firstButton.current,'page');
   await page.evaluate(()=>{window.onPlannerResume?.();window.onPlannerResume?.()});assert.equal(await page.evaluate(()=>tab),first);
  }
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('calendar startup has three compact actions and restores shift colors immediately',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';state.prefs.mainMenu=['calendar','notes','day'];state.prefs.calendarSchedule={mode:'2/2',start:'2026-11-08',pattern:['work','work','off','off'],colors:{work:'#12ab34',day:'#63d8ef',night:'#b38be8',off:'#f3edf9'}};persist()});
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');
  assert.equal(await page.evaluate(()=>tab),'calendar');assert.equal(await page.locator('.calendar-jump').isVisible(),false);assert.equal(await page.locator('#calendar-top-tools').count(),1);assert.equal(await page.locator('#calendar-today').count(),1);
  assert.ok(await page.locator('.calendar-shift-label').count()>0);
  const actions=await page.locator('#calendar-top-tools').evaluate(el=>{const b=el.getBoundingClientRect(),buttons=[...el.querySelectorAll('button')];return {width:b.width,left:buttons[0].getBoundingClientRect().left-b.left,right:b.right-buttons[2].getBoundingClientRect().right,buttons:buttons.map(x=>({width:x.getBoundingClientRect().width,height:x.getBoundingClientRect().height,font:getComputedStyle(x).fontSize,bg:getComputedStyle(x).backgroundColor}))}});
  assert.ok(actions.buttons.length===3&&actions.left>=0,JSON.stringify(actions));assert.ok(actions.right<=14);assert.ok(actions.buttons.every(b=>b.width<120&&b.height===36&&b.font==='12px'&&b.bg==='rgb(251, 248, 255)'));
  await page.locator('#calendar-schedule-open').tap();assert.equal(await page.locator('#calendar-schedule-dialog').isVisible(),true);await page.locator('#calendar-schedule-close').tap();await page.locator('#calendar-today').tap();
  await page.screenshot({path:'work/ui-evidence/calendar-start-115.png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('mixed favorite photo and video previews have the same gap without stretching images',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(async()=>{
   state.prefs.variant='violet';applyTheme();state.wishes=[];
   const sizes=[[600,150],[100,600],[300,300],[500,200]];
   for(let i=0;i<sizes.length;i++){
    const c=document.createElement('canvas');[c.width,c.height]=sizes[i];c.getContext('2d').fillRect(0,0,c.width,c.height);const image=c.toDataURL(),id='spacing-'+i;
    await wishPhoto('put',id,image);state.wishes.push({id,title:'Файл '+i,why:'',done:false,...(i===2?{kind:'video',poster:image,duration:1}:{})});
   }
   persist();navigate(selected,'wishes');
  });
  await page.waitForFunction(()=>[...document.querySelectorAll('.wish-image img')].length===4&&[...document.querySelectorAll('.wish-image img')].every(i=>i.naturalWidth>0));
  for(const width of [393,720]){
   await page.setViewportSize({width,height:851});
   const boxes=await page.locator('.wish-card').evaluateAll(els=>els.map(el=>{const b=el.getBoundingClientRect(),img=el.querySelector('img'),i=img.getBoundingClientRect();return {top:b.top,bottom:b.bottom,height:b.height,imageHeight:i.height,ratio:i.width/i.height,naturalRatio:img.naturalWidth/img.naturalHeight}}));
   for(let i=1;i<boxes.length;i++)assert.ok(Math.abs(boxes[i].top-boxes[i-1].bottom-12)<.6,JSON.stringify(boxes));
   assert.ok(boxes.every(b=>Math.abs(b.height-b.imageHeight)<.6&&Math.abs(b.ratio-4/3)<.02),JSON.stringify(boxes));
  }
  assert.equal(await page.locator('.wish-play').count(),1);
  await page.setViewportSize({width:393,height:851});await page.screenshot({path:'work/ui-evidence/favorites-spacing-116.png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

async function holdCalendarDay(page,day){
 const cell=page.locator(`#cal-${day.slice(0,7)} .cal-cell[data-date="${day}"]`);await cell.scrollIntoViewIfNeeded();const b=await cell.boundingBox(),cdp=await page.context().newCDPSession(page);await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:b.x+b.width/2,y:b.y+b.height/2}]});await page.waitForTimeout(650);await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});await cdp.detach();
 await page.waitForFunction(()=>document.getElementById('calendar-day-settings').open);
}
test('long-press calendar labels and monochrome icons persist, edit and remove without changing schedule',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';state.prefs.mainMenu=['calendar','notes','day'];applyTheme();state.iceMarks=state.iceMarks||{};state.iceMarks.days={'2026-11-11':'black'};persist();navigate('2026-11-08','calendar')});
  const cell=page.locator('#cal-2026-11 [data-date="2026-11-11"]');
  assert.ok(await cell.evaluate(el=>el.getBoundingClientRect().width)>=48);
  await holdCalendarDay(page,'2026-11-11');assert.equal(await page.locator('[data-calendar-day-color=black]').getAttribute('aria-pressed'),'true');assert.equal(await page.locator('#calendar-preview').isVisible().catch(()=>false),false);
  await page.locator('#calendar-day-settings [name=text]').fill('Больница');await page.locator('[data-calendar-icon=hospital]').tap();await page.locator('#calendar-day-settings [type=submit]').tap();
  assert.equal(await cell.locator('.calendar-day-text').innerText(),'Больница');assert.equal(await cell.locator('.calendar-day-icon').evaluate(el=>getComputedStyle(el).color),'rgb(255, 255, 255)');
  assert.equal(await page.evaluate(()=>state.iceMarks.days['2026-11-11']),'black');assert.equal(await page.evaluate(()=>slots('2026-11-11').some(r=>r.text.trim())),false);
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');assert.equal(await page.evaluate(()=>tab),'calendar');assert.equal(await cell.locator('.calendar-day-text').innerText(),'Больница');
  await holdCalendarDay(page,'2026-11-11');await page.locator('#calendar-day-settings [name=text]').fill('');await page.locator('[data-calendar-icon=hospital]').tap();await page.locator('[data-calendar-icon=person]').tap();await page.locator('#calendar-day-settings [type=submit]').tap();assert.equal(await cell.locator('.calendar-day-text').count(),0);assert.equal(await cell.locator('.calendar-day-icon').count(),1);
  await holdCalendarDay(page,'2026-11-12');await page.locator('#calendar-day-settings [name=text]').fill('Прогулка');await page.locator('[data-calendar-icon=person]').tap();await page.locator('#calendar-day-settings [type=submit]').tap();assert.equal(await page.locator('#cal-2026-11 [data-date="2026-11-12"] .calendar-day-icon').evaluate(el=>getComputedStyle(el).color),'rgb(0, 0, 0)');
  await page.screenshot({path:'work/ui-evidence/calendar-labels-117.png'});
  await holdCalendarDay(page,'2026-11-11');await page.locator('#calendar-day-settings-remove').tap();assert.equal(await cell.locator('.calendar-day-note').count(),0);
  await page.waitForTimeout(1500);
  const day=page.locator('#cal-2026-11 [data-date="2026-11-12"]');await day.scrollIntoViewIfNeeded();const b=await day.boundingBox();await page.mouse.click(b.x+b.width/2,b.y+10);await page.waitForTimeout(80);await page.mouse.click(b.x+b.width/2,b.y+10);assert.equal(await page.evaluate(()=>tab),'day');assert.equal(await page.evaluate(()=>selected),'2026-11-12');
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('calendar long press cancels on drag and does not save cancelled edits',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>navigate('2026-11-08','calendar'));
  const cell=page.locator('#cal-2026-11 [data-date="2026-11-12"]');await cell.scrollIntoViewIfNeeded();const b=await cell.boundingBox(),x=b.x+b.width/2,y=b.y+10;
  await page.mouse.move(x,y);await page.mouse.down();await page.mouse.move(x,y-30,{steps:4});await page.waitForTimeout(650);await page.mouse.up();assert.equal(await page.locator('#calendar-day-settings').isVisible(),false);
  await holdCalendarDay(page,'2026-11-12');await page.locator('#calendar-day-settings [name=text]').fill('Не сохранять');await page.locator('#calendar-day-settings-close').tap();assert.equal(await cell.locator('.calendar-day-note').count(),0);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('calendar day settings share day colors with schedule and keep draft changes cancellable',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();navigate('2026-11-08','calendar')});
  const cell=page.locator('#cal-2026-11 [data-date="2026-11-12"]');
  assert.ok(await cell.evaluate(el=>el.getBoundingClientRect().width)>52);assert.equal(await page.locator('#cal-2026-11 .cal-grid').evaluate(el=>getComputedStyle(el).columnGap),'1px');
  await holdCalendarDay(page,'2026-11-12');await page.locator('#calendar-day-color-toggle').tap();await page.locator('[data-calendar-day-color=black]').tap();await page.locator('[data-calendar-icon=dumbbell]').tap();await page.locator('#calendar-day-settings [name=text]').fill('Зал');await page.locator('#calendar-day-settings [type=submit]').tap();
  assert.equal(await page.evaluate(()=>dayColor('2026-11-12')),'black');assert.equal(await cell.locator('.calendar-day-icon').evaluate(el=>getComputedStyle(el).color),'rgb(255, 255, 255)');
  await page.evaluate(()=>navigate('2026-11-12','day'));assert.equal(await page.evaluate(()=>dayColor(selected)),'black');
  await page.evaluate(()=>navigate('2026-11-12','calendar'));await holdCalendarDay(page,'2026-11-12');assert.equal(await page.locator('[data-calendar-day-color=black]').getAttribute('aria-pressed'),'true');await page.locator('#calendar-day-color-toggle').tap();await page.locator('[data-calendar-day-color=green]').tap();await page.locator('#calendar-day-settings-close').tap();assert.equal(await page.evaluate(()=>dayColor('2026-11-12')),'black');
  await holdCalendarDay(page,'2026-11-12');await page.locator('#calendar-day-color-toggle').tap();await page.locator('[data-calendar-day-color=green]').tap();await page.locator('#calendar-day-settings [type=submit]').tap();assert.equal(await page.evaluate(()=>dayColor('2026-11-12')),'green');assert.equal(await cell.locator('.calendar-day-icon').evaluate(el=>getComputedStyle(el).color),'rgb(0, 0, 0)');
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');assert.equal(await page.evaluate(()=>dayColor('2026-11-12')),'green');
  await page.evaluate(()=>navigate('2026-11-12','calendar'));await holdCalendarDay(page,'2026-11-12');await page.locator('#calendar-day-color-toggle').tap();await page.locator('[data-calendar-day-color=none]').tap();await page.locator('#calendar-day-settings [type=submit]').tap();assert.equal(await page.evaluate(()=>dayColor('2026-11-12')),'none');assert.equal(await cell.locator('.calendar-day-text').innerText(),'Зал');
  await page.screenshot({path:'work/ui-evidence/calendar-colors-118.png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('multiple calendar icons toggle independently, scale and survive relaunch alongside legacy icons',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';state.prefs.mainMenu=['calendar','notes','day'];state.prefs.calendarDayNotes={'2026-11-12':{text:'Зал и врач',icon:'dumbbell'}};applyTheme();persist();navigate('2026-11-08','calendar')});
  const icons=page.locator('#cal-2026-11 [data-date="2026-11-12"] .calendar-day-icon');
  assert.equal(await icons.count(),1);assert.equal(await icons.first().evaluate(el=>el.getBoundingClientRect().width),23);
  await holdCalendarDay(page,'2026-11-12');assert.equal(await page.locator('[data-calendar-icon=dumbbell]').getAttribute('aria-pressed'),'true');await page.locator('[data-calendar-icon=hospital]').tap();assert.equal(await page.locator('[data-calendar-icon=dumbbell]').getAttribute('aria-pressed'),'true');await page.locator('#calendar-day-settings [type=submit]').tap();
  assert.equal(await icons.count(),2);assert.equal(await icons.first().evaluate(el=>el.getBoundingClientRect().width),20);
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');assert.equal(await icons.count(),2);
  await holdCalendarDay(page,'2026-11-12');await page.locator('[data-calendar-icon=person]').tap();await page.locator('[data-calendar-icon=work]').tap();await page.locator('#calendar-day-settings [type=submit]').tap();assert.equal(await icons.count(),4);assert.equal(await icons.first().evaluate(el=>el.getBoundingClientRect().width),14);
  assert.ok(await icons.evaluateAll(els=>els.every(el=>{const b=el.getBoundingClientRect(),c=el.closest('.cal-cell').getBoundingClientRect();return b.left>=c.left&&b.right<=c.right})));await page.screenshot({path:'work/ui-evidence/calendar-multi-icons-119.png'});
  await holdCalendarDay(page,'2026-11-12');await page.locator('[data-calendar-icon=hospital]').tap();await page.locator('#calendar-day-settings [type=submit]').tap();assert.equal(await icons.count(),3);
  await holdCalendarDay(page,'2026-11-12');await page.locator('[data-calendar-icon=""]').tap();await page.locator('#calendar-day-settings [type=submit]').tap();assert.equal(await icons.count(),0);assert.equal(await page.locator('#cal-2026-11 [data-date="2026-11-12"] .calendar-day-text').innerText(),'Зал и врач');assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

async function dragMenuItem(page,id,target,last=false){
 const source=page.locator(`[data-more-menu="${id}"]`),destination=page.locator(`[data-more-menu="${target}"]`);await source.scrollIntoViewIfNeeded();const a=await source.boundingBox(),b=await destination.boundingBox(),cdp=await page.context().newCDPSession(page),x=a.x+a.width/2,y=a.y+a.height/2,end=last?b.y+b.height-3:b.y+3;
 await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x,y}]});await page.waitForTimeout(520);assert.equal(await page.locator('.more-menu-drag-ghost').isVisible(),true);
 for(let i=1;i<=6;i++)await cdp.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x,y:y+(end-y)*i/6}]});
 await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});await cdp.detach();
}
test('more menu excludes bottom sections, exposes all remaining sections and opens reminders',async()=>{
 const {page,context,errors}=await open();
 try{
  for(const menu of [['day','calendar','notes'],['notes','workout','savings'],['events','wishes','week']]){
   await page.evaluate(menu=>{state.prefs.mainMenu=menu;render()},menu);await page.locator('#ice-add').tap();
   const sections=await page.locator('[data-more-menu]').evaluateAll(els=>els.filter(el=>el.parentElement.id==='ice-tools-list').map(el=>el.dataset.moreMenu));
   const all=['day','week','calendar','notes','savings','events','wishes','workout','photos','calculator','settings'];assert.deepEqual([...sections].sort(),all.filter(id=>!menu.includes(id)).sort());assert.equal(new Set(sections).size,sections.length);
   await page.locator('[data-close="ice-menu-dialog"]').tap();
  }
  await page.evaluate(()=>{state.prefs.mainMenu=['day','calendar','notes'];render()});await page.locator('#ice-add').tap();await page.locator('[data-more-menu=events]').tap();assert.equal(await page.evaluate(()=>tab),'events');assert.equal(await page.locator('#ice-menu-dialog').isVisible(),false);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('long-hold touch dragging reorders menu and persists without opening a section',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';state.prefs.mainMenu=['day','calendar','notes'];applyTheme();render()});await page.locator('#ice-add').tap();
  await dragMenuItem(page,'workout','wishes');assert.equal(await page.locator('#ice-tools-list>button').first().getAttribute('data-more-menu'),'workout');assert.equal(await page.evaluate(()=>tab),'day');assert.equal(await page.locator('#ice-menu-dialog').isVisible(),true);
  await dragMenuItem(page,'savings','settings',true);assert.equal(await page.locator('#ice-tools-list>button').last().getAttribute('data-more-menu'),'savings');assert.equal(await page.locator('.more-menu-drag-ghost').count(),0);
  await page.locator('[data-close="ice-menu-dialog"]').tap();await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');await page.locator('#ice-add').tap();assert.equal(await page.locator('#ice-tools-list>button').first().getAttribute('data-more-menu'),'workout');assert.equal(await page.locator('#ice-tools-list>button').last().getAttribute('data-more-menu'),'savings');
  await page.screenshot({path:'work/ui-evidence/reordered-menu-121.png'});await page.locator('[data-more-menu=workout]').tap();assert.equal(await page.evaluate(()=>tab),'workout');
  await page.evaluate(()=>{state.prefs.mainMenu=['workout','calendar','notes'];persist();render()});await page.locator('#ice-add').tap();assert.equal(await page.locator('#ice-tools-list [data-more-menu=workout]').count(),0);assert.equal(await page.locator('#ice-tools-list [data-more-menu=day]').count(),1);await page.locator('[data-close="ice-menu-dialog"]').tap();
  await page.evaluate(()=>{state.prefs.mainMenu=['day','calendar','notes'];persist();render()});await page.locator('#ice-add').tap();assert.equal(await page.locator('#ice-tools-list>button').first().getAttribute('data-more-menu'),'workout');assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

async function swipeDateStrip(page,left=true){
 const b=await page.locator('.home-date-strip').boundingBox(),x=left?b.x+b.width*.85:b.x+b.width*.15,end=left?b.x+b.width*.15:b.x+b.width*.85,y=b.y+b.height/2,cdp=await page.context().newCDPSession(page);
 await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x,y}]});for(let i=1;i<=10;i++){await cdp.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:x+(end-x)*i/10,y}]});await page.waitForTimeout(20)}await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});await cdp.detach();await page.waitForTimeout(250);
}
test('home dates swipe both ways and open tomorrow directly to add a task',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();navigate('2026-11-08','day')});
  const nav=page.locator('.home-date-strip');const bounds=await nav.evaluate(el=>{const n=el.getBoundingClientRect(),b=el.querySelector('[aria-current=date]').getBoundingClientRect();return {width:b.width,expected:(el.clientWidth-26)/7-4,right:n.right-b.right,left:b.left-n.left}});assert.ok(Math.abs(bounds.width-bounds.expected)<1);assert.ok(bounds.right>=6&&bounds.left>=6,JSON.stringify(bounds));const start=await nav.evaluate(el=>el.scrollLeft);await swipeDateStrip(page);const forward=await nav.evaluate(el=>el.scrollLeft);assert.ok(forward>start+60);assert.equal(await page.evaluate(()=>selected),'2026-11-08');
  const tomorrow=page.locator('.home-date-strip [data-date="2026-11-09"]');await tomorrow.tap();assert.equal(await page.evaluate(()=>selected),'2026-11-09');assert.equal(await page.evaluate(()=>tab),'day');assert.equal(await page.locator('.home-date-strip [aria-current=date]').getAttribute('data-date'),'2026-11-09');
  await page.locator('#violet-add-task').tap();await page.locator('#violet-editor-text').fill('План на завтра');await page.locator('#violet-editor-start').fill('10:00');await page.locator('#violet-editor-end').fill('10:30');await page.locator('#violet-editor-done').tap();assert.equal(await page.locator('.violet-event-card').filter({hasText:'План на завтра'}).count(),1);
  const firstVisible=el=>{const left=el.getBoundingClientRect().left;return [...el.children].find(b=>b.getBoundingClientRect().right>left+8).dataset.date};const before=await nav.evaluate(firstVisible);await swipeDateStrip(page,false);assert.ok(await nav.evaluate(firstVisible)<before);
  await page.locator('.home-date-strip [data-date="2026-11-08"]').tap();assert.equal(await page.evaluate(()=>selected),'2026-11-08');assert.equal(await page.locator('.violet-event-card').filter({hasText:'План на завтра'}).count(),0);
  await page.screenshot({path:'work/ui-evidence/home-scroll-dates-122.png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('date strip extends in both directions without duplicate dates or losing day selection',async()=>{
 const {page,context,errors}=await open();
 try{
  for(const variant of Object.keys(palettes)){
   await page.evaluate(v=>{state.prefs.variant=v;applyTheme();navigate('2026-12-31','day')},variant);
   const nav=page.locator('.home-date-strip');assert.equal(await page.locator('.home-date-strip [aria-current=date]').getAttribute('data-date'),'2026-12-31');
   const initial=await nav.locator('button').count();await nav.evaluate(el=>el.scrollLeft=0);await page.waitForTimeout(70);assert.ok(await nav.locator('button').count()>initial);
   const after=await nav.locator('button').count();await nav.evaluate(el=>el.scrollLeft=el.scrollWidth);await page.waitForTimeout(70);assert.ok(await nav.locator('button').count()>after);
   const dates=await nav.locator('button').evaluateAll(els=>els.map(el=>el.dataset.date));assert.equal(new Set(dates).size,dates.length);assert.ok(dates.includes('2027-01-01'));assert.equal(await page.evaluate(()=>selected),'2026-12-31');
  }
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('calendar photos keep original bytes in Photos Calendar folder, show date markers and survive relaunch',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';state.prefs.mainMenu=['calendar','photos','day'];applyTheme();persist();navigate('2026-11-08','calendar')});
  await holdCalendarDay(page,'2026-11-12');
  const png=Buffer.from(await page.evaluate(()=>{const c=document.createElement('canvas');c.width=80;c.height=120;const x=c.getContext('2d');x.fillStyle='#c59af2';x.fillRect(0,0,80,120);return c.toDataURL().split(',')[1]}),'base64');
  await page.locator('#calendar-photo-picker').setInputFiles([{name:'first-original.png',mimeType:'image/png',buffer:png},{name:'second-original.png',mimeType:'image/png',buffer:png}]);
  await page.waitForFunction(()=>document.querySelectorAll('.calendar-photo-thumb').length===2);
  assert.equal(await page.locator('#cal-2026-11 [data-date="2026-11-12"] .calendar-photo-badge small').innerText(),'2');
  const stored=await page.evaluate(async()=>{const rows=(await mediaQuery()).filter(r=>r.calendarDate==='2026-11-12');return {count:rows.length,bytes:await Promise.all(rows.map(async r=>Array.from(new Uint8Array(await r.blob.arrayBuffer())))),folder:state.mediaFolders.find(f=>f.id===rows[0].folder)?.name}});
  assert.equal(stored.count,2);assert.equal(stored.folder,'Календарь');for(const bytes of stored.bytes)assert.deepEqual(Buffer.from(bytes),png);
  await page.locator('[data-calendar-photo-view]').first().tap();await page.locator('#calendar-photo-gallery').waitFor({state:'visible'});await page.locator('#calendar-gallery-close').tap();await page.locator('#calendar-day-settings-close').tap();
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');await page.waitForFunction(()=>document.querySelector('#cal-2026-11 [data-date="2026-11-12"] .calendar-photo-badge small')?.textContent==='2');
  await holdCalendarDay(page,'2026-11-12');assert.equal(await page.locator('.calendar-photo-thumb').count(),2);await page.locator('#calendar-photo-folder').tap();assert.equal(await page.evaluate(()=>tab),'photos');
  await page.waitForFunction(()=>document.querySelectorAll('.notes-media-item').length===2);assert.equal(await page.locator('.calendar-photo-date').first().innerText(),'12 ноября 2026 г.');
  await page.locator('[data-media-preview]').first().tap();await page.locator('#notes-media-viewer').waitFor({state:'visible'});await page.locator('[data-media-viewer-close]').tap();
  await page.evaluate(()=>navigate('2026-11-08','calendar'));await holdCalendarDay(page,'2026-11-12');await page.locator('[data-calendar-photo-detach]').first().tap();await page.waitForFunction(()=>document.querySelectorAll('.calendar-photo-thumb').length===1);assert.equal(await page.evaluate(async()=>(await mediaQuery()).length),2);
  await page.locator('#calendar-day-settings-close').tap();assert.equal(await page.locator('#cal-2026-11 [data-date="2026-11-12"] .calendar-photo-badge small').innerText(),'1');
  await page.screenshot({path:'work/ui-evidence/calendar-photo-marker-123.png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('calendar photo button opens swipe gallery and closes back to the same preview and calendar',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(async()=>{
   state.prefs.variant='violet';applyTheme();
   for(let i=0;i<3;i++){const c=document.createElement('canvas');c.width=80;c.height=120;const x=c.getContext('2d');x.fillStyle=['red','blue','green'][i];x.fillRect(0,0,80,120);const blob=await new Promise(resolve=>c.toBlob(resolve));await mediaPut({id:'gallery-'+i,folder:'calendar-fixture',name:'Фото '+i+'.png',type:'image/png',blob,created:i,calendarDate:i<2?'2026-11-12':'2026-11-13'})}
   ensureHourlyDay('2026-11-12').forEach((r,i)=>{r.text='Запись '+i});navigate('2026-11-08','calendar');
  });
  await page.locator('#cal-2026-11 [data-date="2026-11-12"]').tap();assert.equal(await page.locator('#calendar-preview').isVisible(),true);
  const actionBoxes=await page.locator('#calendar-preview .dialog-actions button').evaluateAll(els=>els.map(el=>{const b=el.getBoundingClientRect();return {top:b.top,bottom:b.bottom}}));assert.equal(actionBoxes.length,2);assert.ok(Math.abs(actionBoxes[0].top-actionBoxes[1].top)<1);
  const initial=await page.evaluate(()=>({tab,selected,scroll:document.getElementById('view').scrollTop,preview:document.getElementById('calendar-preview').innerHTML}));
  await page.locator('[data-calendar-photos-open="2026-11-12"]').tap();await page.locator('#calendar-photo-gallery').waitFor({state:'visible'});assert.equal(await page.locator('.calendar-gallery-page').count(),2);assert.equal(await page.locator('#calendar-gallery-count').innerText(),'1 / 2');assert.equal(await page.locator('#calendar-day-settings').isVisible(),false);
  const b=await page.locator('#calendar-gallery-track').boundingBox(),cdp=await context.newCDPSession(page),y=b.y+b.height/2;
  async function swipe(left){const x=left?b.x+b.width*.8:b.x+b.width*.2,end=left?b.x+b.width*.2:b.x+b.width*.8;await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x,y}]});for(let i=1;i<=10;i++){await cdp.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:x+(end-x)*i/10,y}]});await page.waitForTimeout(20)}await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]})}
  await swipe(true);await page.waitForFunction(()=>document.getElementById('calendar-gallery-count').textContent==='2 / 2');await page.waitForTimeout(250);await swipe(false);await page.waitForFunction(()=>document.getElementById('calendar-gallery-count').textContent==='1 / 2');await cdp.detach();
  await page.locator('#calendar-gallery-close').tap();assert.equal(await page.locator('#calendar-photo-gallery').isVisible(),false);assert.equal(await page.locator('#calendar-preview').isVisible(),true);
  assert.deepEqual(await page.evaluate(()=>({tab,selected,scroll:document.getElementById('view').scrollTop,preview:document.getElementById('calendar-preview').innerHTML})),initial);
  await page.locator('[data-calendar-photos-open="2026-11-12"]').tap();assert.equal(await page.locator('#calendar-gallery-count').innerText(),'1 / 2');await page.keyboard.press('Escape');assert.equal(await page.locator('#calendar-preview').isVisible(),true);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('week entries follow actual start times and show saved half-hour intervals without reordering stored slots',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{
   state.prefs.variant='violet';applyTheme();const rows=ensureHourlyDay('2026-11-09');
   const tasks=[['06:00','06:40','Подъём'],['07:30','08:00','Завтрак'],['06:40','07:30','Прогулка'],['15:00','16:00','Тренировка'],['08:00','10:00','Работа'],['12:30','13:00','Обед']];
   tasks.forEach(([time,endTime,text],i)=>Object.assign(rows[i],{time,endTime,text}));window.weekFixture=JSON.stringify(state.hourlyDays);navigate('2026-11-09','week');
  });
  const entries=await page.locator('.overview').first().locator('.preview-line').evaluateAll(els=>els.map(el=>({time:el.querySelector('.preview-time').textContent,title:el.querySelector('p').textContent})));
  assert.deepEqual(entries,[{time:'06:00–06:40',title:'Подъём'},{time:'06:40–07:30',title:'Прогулка'},{time:'07:30–08:00',title:'Завтрак'},{time:'08:00–10:00',title:'Работа'},{time:'12:30–13:00',title:'Обед'},{time:'15:00–16:00',title:'Тренировка'}]);
  assert.equal(await page.evaluate(()=>JSON.stringify(state.hourlyDays)===window.weekFixture),true);
  await page.screenshot({path:'work/ui-evidence/week-chronological-127.png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Photos albums show three square covers per row, fitting names and correct file counts',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(async()=>{
   state.prefs.variant='violet';applyTheme();state.mediaFolders=[{id:'album-calendar',name:'Календарь'},{id:'album-photo',name:'Фотографии'}];
   const c=document.createElement('canvas');c.width=100;c.height=80;const ctx=c.getContext('2d');ctx.fillStyle='#c59af2';ctx.fillRect(0,0,100,80);const blob=await new Promise(resolve=>c.toBlob(resolve));
   await mediaPut({id:'album-file-one',folder:'album-calendar',name:'Оригинал.png',type:'image/png',blob,created:1});
   await mediaPut({id:'album-file-two',folder:'album-photo',name:'Фото.png',type:'image/png',blob,created:2});
   await mediaPut({id:'album-file-three',folder:'album-photo',name:'Фото 2.png',type:'image/png',blob,created:3});
   navigate(selected,'photos');
  });
  await page.waitForFunction(()=>document.querySelector('[data-album-id="album-calendar"] .notes-album-count')?.textContent==='1');
  const initial=await page.locator('.notes-album').first().evaluate(el=>el.getBoundingClientRect().width);assert.equal(await page.locator('.notes-album').count(),2);
  assert.equal(await page.locator('[data-album-id=album-photo] .notes-album-count').innerText(),'2');
  assert.equal(await page.locator('[data-album-id=album-calendar] .notes-album-name').evaluate(el=>el.scrollWidth<=el.clientWidth),true);
  await page.evaluate(()=>{state.mediaFolders.push({id:'album-empty',name:'Пустая'},{id:'album-long',name:'Длинное название папки с фотографиями'});persist();renderPhotos()});await page.waitForFunction(()=>document.querySelector('[data-album-id="album-empty"] .notes-album-count')?.textContent==='0');
  const layout=await page.locator('.notes-album').evaluateAll(els=>els.map(el=>{const b=el.getBoundingClientRect(),cover=el.querySelector('.notes-album-cover').getBoundingClientRect();return {top:b.top,left:b.left,width:b.width,coverWidth:cover.width,coverHeight:cover.height}}));
  assert.ok(Math.abs(layout[0].width-initial)<1);assert.equal(layout[0].top,layout[2].top);assert.ok(layout[3].top>layout[0].top);assert.ok(layout.every(b=>Math.abs(b.coverWidth-b.coverHeight)<1));
  assert.equal(await page.locator('.notes-album-cover img').count(),2);assert.equal(await page.locator('[data-album-id=album-calendar] .notes-album-cover svg').count(),0);assert.equal(await page.locator('[data-album-id=album-empty] .notes-album-cover svg').count(),1);
  await page.screenshot({path:'work/ui-evidence/note-albums-128.png'});
  await page.locator('[data-media-folder-open=album-calendar]').tap();await page.waitForFunction(()=>document.querySelectorAll('.notes-media-item').length===1);assert.equal(await page.locator('.notes-media-toolbar strong').innerText(),'Календарь');
  await page.locator('[data-media-back]').tap();await page.locator('[data-media-folder-menu=album-empty]').tap();assert.equal(await page.locator('#notes-media-sheet').isVisible(),true);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('album cover can display a frame from an original video file',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(async()=>{
   const c=document.createElement('canvas');c.width=80;c.height=60;const x=c.getContext('2d');x.fillStyle='orange';x.fillRect(0,0,80,60);const stream=c.captureStream(10),chunks=[],recorder=new MediaRecorder(stream,{mimeType:'video/webm'});
   const done=new Promise(resolve=>{recorder.ondataavailable=e=>chunks.push(e.data);recorder.onstop=resolve});recorder.start();await new Promise(resolve=>setTimeout(resolve,200));recorder.stop();await done;stream.getTracks().forEach(t=>t.stop());const blob=new Blob(chunks,{type:'video/webm'});
   state.mediaFolders=[{id:'video-album',name:'Видео'}];await mediaPut({id:'video-cover',folder:'video-album',name:'Original.webm',type:'video/webm',blob,created:1});navigate(selected,'photos');
  });
  await page.waitForFunction(()=>document.querySelector('.notes-album-cover video')?.readyState>=2);assert.equal(await page.locator('.notes-album-count').innerText(),'1');assert.equal(await page.locator('.notes-album-video').isVisible(),true);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('note list cards have consistent compact previews with two text lines and both dates',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{
   const now=Date.now();state.prefs.variant='violet';applyTheme();state.notes=[{id:'short-preview',title:'Короткая',text:'Одна строка',created:now,updated:now},{id:'long-preview',title:'Длинное название заметки '.repeat(8),text:'Первая строка\nВторая строка\n'+('Всё остальное остаётся внутри заметки\n'.repeat(100)),created:now-1000,updated:now},{id:'empty-preview',title:'',text:'',created:now,updated:now}];persist();navigate(selected,'notes');
  });
  const cards=await page.locator('#notes-list .note-card').evaluateAll(els=>els.map(el=>({height:el.getBoundingClientRect().height,text:el.querySelector('p').getBoundingClientRect().height,dates:[...el.querySelectorAll('small')].map(x=>x.textContent),clamp:getComputedStyle(el.querySelector('p')).webkitLineClamp})));
  assert.equal(cards.length,3);assert.ok(cards.every(c=>c.height===124&&c.text===36&&c.clamp==='2'&&c.dates.length===2));assert.ok(cards.every(c=>c.dates[0].startsWith('Создано:')&&c.dates[1].startsWith('Изменено:')));
  await page.screenshot({path:'work/ui-evidence/compact-note-previews-129.png'});
  await page.locator('[data-note-open=long-preview]').tap();assert.ok((await page.locator('#note-rich').innerText()).includes('Всё остальное остаётся внутри заметки'));assert.equal(await page.evaluate(()=>state.notes.find(n=>n.id==='long-preview').text.split('\n').length),103);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('calendar day settings open compact with collapsed colors and readily accessible icons and photos',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();navigate('2026-11-08','calendar')});await holdCalendarDay(page,'2026-11-12');
  assert.equal(await page.locator('#calendar-day-color-choices').isVisible(),false);assert.equal(await page.locator('#calendar-day-color-toggle').getAttribute('aria-expanded'),'false');
  const positions=await page.evaluate(()=>{const d=document.getElementById('calendar-day-settings').getBoundingClientRect(),photo=document.getElementById('calendar-photo-add').getBoundingClientRect(),icons=document.querySelector('.calendar-icon-choices').getBoundingClientRect();return {bottom:d.bottom,photoBottom:photo.bottom,iconsBottom:icons.bottom,scroll:document.getElementById('calendar-day-settings').scrollTop}});assert.equal(positions.scroll,0);assert.ok(positions.photoBottom<positions.bottom&&positions.iconsBottom<positions.bottom,JSON.stringify(positions));
  await page.locator('#calendar-day-color-toggle').tap();assert.equal(await page.locator('#calendar-day-color-choices').isVisible(),true);await page.locator('[data-calendar-day-color=green]').tap();assert.equal(await page.locator('#calendar-day-color-choices').isVisible(),false);assert.ok((await page.locator('#calendar-day-color-name').innerText()).includes('Салатовый'));
  await page.locator('[data-calendar-icon=person]').tap();await page.locator('#calendar-day-settings [type=submit]').tap();assert.equal(await page.evaluate(()=>dayColor('2026-11-12')),'green');
  await holdCalendarDay(page,'2026-11-12');assert.equal(await page.locator('#calendar-day-color-choices').isVisible(),false);assert.equal(await page.locator('[data-calendar-day-color=green]').getAttribute('aria-pressed'),'true');
  await page.screenshot({path:'work/ui-evidence/compact-day-settings-130.png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('section actions retain top alignment and savings uses its contrasting goal header',async()=>{
 const {page,context,errors}=await open();
 try{
  const tops=[];
  for(const [section,selector] of [['calendar','#calendar-top-tools button'],['week','.toolbar .nav .btn'],['notes','.notes-tools .btn'],['workout','.workout-heading button'],['wishes','.wishes-heading-actions .btn'],['events','.events-tools .btn'],['savings','#savings-configure']]){
   await page.evaluate(section=>{state.prefs.variant='violet';applyTheme();navigate(selected,section)},section);
   const buttons=await page.locator(selector).evaluateAll(els=>els.map(el=>{const b=el.getBoundingClientRect(),s=getComputedStyle(el);return {top:b.top,height:b.height,bg:s.backgroundColor,ink:s.color,font:s.fontSize,family:s.fontFamily}}));
   assert.ok(buttons.length>0,section);if(section==='savings'){assert.ok(buttons.every(b=>b.ink==='rgb(255, 255, 255)'),JSON.stringify({section,buttons}));assert.equal(await page.locator('.savings-top').evaluate(el=>getComputedStyle(el).backgroundColor),'rgb(101, 55, 142)')}else{assert.ok(buttons.every(b=>b.height===36&&b.bg==='rgb(251, 248, 255)'&&b.ink==='rgb(23, 19, 34)'&&b.font==='12px'),JSON.stringify({section,buttons}));tops.push({section,top:buttons[0].top});}
   if(section==='calendar')assert.equal(await page.locator('#calendar-top-tools svg').count(),0);
   if(section==='week'){assert.equal(await page.locator('.app-heading').isVisible(),false);assert.equal(await page.locator('#date').isVisible(),true)}
  }
  assert.ok(tops.every(t=>Math.abs(t.top-tops[0].top)<1),JSON.stringify(tops));
  await page.evaluate(()=>navigate(selected,'calendar'));await page.screenshot({path:'work/ui-evidence/light-controls-calendar-131.png'});
  await page.evaluate(()=>navigate(selected,'week'));await page.screenshot({path:'work/ui-evidence/light-controls-week-131.png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('week keeps date picker and arrows for moving between weeks',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>navigate('2026-11-09','week'));assert.equal(await page.locator('#date').isVisible(),true);
  await page.locator('#next').tap();assert.equal(await page.evaluate(()=>selected),'2026-11-16');assert.equal(await page.evaluate(()=>tab),'week');
  await page.locator('#prev').tap();assert.equal(await page.evaluate(()=>selected),'2026-11-09');
  await page.locator('#date').fill('2026-12-14');await page.locator('#date').dispatchEvent('change');assert.equal(await page.evaluate(()=>selected),'2026-12-14');assert.equal(await page.evaluate(()=>tab),'week');
  await page.locator('#today').tap();assert.equal(await page.evaluate(()=>selected),await page.evaluate(()=>iso()));assert.equal(await page.evaluate(()=>tab),'week');assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('new everyday icons are searchable and categorized, and running plus basketball persist on a calendar day',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';state.prefs.mainMenu=['calendar','notes','day'];applyTheme();persist();navigate('2026-11-08','calendar')});await holdCalendarDay(page,'2026-11-12');
  assert.ok(await page.locator('[data-calendar-icon]').count()>=40);await page.locator('[data-icon-category=sport]').tap();assert.equal(await page.locator('[data-calendar-icon=run]').isVisible(),true);assert.equal(await page.locator('[data-calendar-icon=ball-basketball]').isVisible(),true);assert.equal(await page.locator('[data-calendar-icon=wallet]').isVisible(),false);
  await page.locator('[data-calendar-icon=run]').tap();await page.locator('#calendar-icon-search').fill('баскет');assert.equal(await page.locator('[data-calendar-icon=ball-basketball]').isVisible(),true);await page.locator('[data-calendar-icon=ball-basketball]').tap();
  await page.locator('[data-icon-category=selected]').tap();assert.equal(await page.locator('.calendar-icon-choices [aria-pressed=true]:visible').count(),2);
  await page.locator('#calendar-day-settings [type=submit]').tap();assert.equal(await page.locator('#cal-2026-11 [data-date="2026-11-12"] .calendar-day-icon').count(),2);
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');assert.equal(await page.locator('#cal-2026-11 [data-date="2026-11-12"] .calendar-day-icon').count(),2);
  await holdCalendarDay(page,'2026-11-12');await page.locator('[data-icon-category=all]').tap();await page.screenshot({path:'work/ui-evidence/calendar-icons-132.png'});await page.locator('#calendar-icon-search').fill('зубы');assert.equal(await page.locator('[data-calendar-icon=dental]').isVisible(),true);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('calendar icon groups align at the bottom regardless of text, task count and photo badges',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(async()=>{
   state.prefs.variant='violet';applyTheme();state.prefs.calendarDayNotes={'2026-11-09':{text:'Зал и врач',icons:['dumbbell','hospital']},'2026-11-10':{text:'',icons:['run']},'2026-11-11':{text:'Важная встреча в больнице',icons:['hospital']}};
   ensureHourlyDay('2026-11-09')[0].text='Дело';const c=document.createElement('canvas');c.width=10;c.height=10;const blob=await new Promise(resolve=>c.toBlob(resolve));await mediaPut({id:'alignment-photo',folder:'calendar',name:'Фото.png',type:'image/png',blob,created:1,calendarDate:'2026-11-11'});navigate('2026-11-09','calendar');
  });
  assert.equal(await page.locator('.calendar-month .cal-cell .dots').count(),0);assert.equal(await page.locator('#cal-2026-11 [data-date="2026-11-09"] .cal-count').innerText(),'1 бл.');
  const layout=await page.evaluate(()=>['2026-11-09','2026-11-10','2026-11-11'].map(date=>{const cell=document.querySelector('#cal-2026-11 [data-date="'+date+'"]'),c=cell.getBoundingClientRect(),icons=cell.querySelector('.calendar-day-icons').getBoundingClientRect(),text=cell.querySelector('.calendar-day-text')?.getBoundingClientRect(),photo=cell.querySelector('.calendar-photo-badge')?.getBoundingClientRect();return {date,bottom:icons.bottom,offset:c.bottom-icons.bottom,textBottom:text?.bottom,photoBottom:photo?.bottom,iconsTop:icons.top}}));
  assert.ok(layout.every(x=>Math.abs(x.bottom-layout[0].bottom)<1),JSON.stringify(layout));assert.ok(layout.every(x=>x.offset>=6&&x.offset<=10),JSON.stringify(layout));assert.ok(layout.every(x=>(!x.textBottom||x.textBottom<x.iconsTop)&&(!x.photoBottom||x.photoBottom<x.iconsTop)),JSON.stringify(layout));
  await page.screenshot({path:'work/ui-evidence/calendar-bottom-icons-133.png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('header artwork swipes independently from dates, cycles to swoosh and persists after relaunch',async()=>{
 const {page,context,errors}=await open();
 try{
  const samples=['leaves','car','earth','sound','city','basketball','silk','wave'].map((id,i)=>({id,title:id,src:'data:image/svg+xml,'+encodeURIComponent(`<svg xmlns="http://www.w3.org/2000/svg" width="300" height="100"><rect width="300" height="100" fill="hsl(${i*40},50%,50%)"/></svg>`)}));
  await page.route('**/header-artworks.js',route=>route.fulfill({contentType:'text/javascript',body:'window.plannerHeaderImages='+JSON.stringify(samples)}));
  await page.evaluate(()=>{state.prefs.variant='violet';persist()});await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');
  const hit=page.locator('.header-artwork-swipe');
  async function swipe(left=true,vertical=false){const b=await hit.boundingBox(),x=left?b.x+b.width*.8:b.x+b.width*.2,y=b.y+b.height*.5,end=left?b.x+b.width*.2:b.x+b.width*.8,cdp=await context.newCDPSession(page);await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x,y}]});for(let i=1;i<=8;i++){await cdp.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:vertical?x:x+(end-x)*i/8,y:vertical?y+45*i/8:y}]});await page.waitForTimeout(20)}await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});await cdp.detach()}
  const date=await page.evaluate(()=>selected);await swipe();assert.equal(await page.evaluate(()=>state.prefs.headerArtwork),'leaves');assert.equal(await page.locator('.header-artwork-image').isVisible(),true);assert.equal(await page.evaluate(()=>selected),date);
  await swipe();assert.equal(await page.evaluate(()=>state.prefs.headerArtwork),'car');await swipe(false);assert.equal(await page.evaluate(()=>state.prefs.headerArtwork),'leaves');await swipe(true,true);assert.equal(await page.evaluate(()=>state.prefs.headerArtwork),'leaves');
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');assert.equal(await page.evaluate(()=>state.prefs.headerArtwork),'leaves');assert.equal(await page.locator('.ice-tribute').getAttribute('data-header-artwork'),'image');
  await swipeDateStrip(page);assert.equal(await page.evaluate(()=>state.prefs.headerArtwork),'leaves');await swipe(false);assert.equal(await page.evaluate(()=>state.prefs.headerArtwork),'swoosh');assert.equal(await page.locator('.header-artwork-image').isVisible(),false);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});


test('all ten original header pictures decode and remain selected after relaunch',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';state.prefs.mainMenu=['day','calendar','notes'];applyTheme();persist();navigate(selected,'day')});
  const count=await page.evaluate(async()=>{for(const picture of window.plannerHeaderImages){const image=new Image();image.src=picture.src;await image.decode();if(!image.naturalWidth||!image.naturalHeight)throw new Error(picture.src)}return window.plannerHeaderImages.length});assert.equal(count,10);
  const hit=page.locator('.header-artwork-swipe');await hit.focus();
  for(let i=1;i<=10;i++){await hit.press('ArrowRight');assert.equal(await page.evaluate(()=>state.prefs.headerArtwork),'header-'+String(i).padStart(2,'0'));await page.locator('.header-artwork-image').evaluate(image=>image.decode());
   const layout=await page.locator('.header-artwork-image').evaluate(image=>({width:image.getBoundingClientRect().width,mask:getComputedStyle(image).maskImage,fade:image.dataset.edgeFade,hero:image.parentElement.getBoundingClientRect().height}));assert.equal(layout.width,i===6?389:336);assert.equal(layout.hero,124);assert.equal(layout.fade,[4,5,6,7,8].includes(i)?'both':i===10?'right':'none');assert.equal(layout.mask==='none',![4,5,6,7,8,10].includes(i));
   if(i===6)await page.screenshot({path:'work/ui-evidence/header-city-135.png'});
  }
  await page.screenshot({path:'work/ui-evidence/header-original-134.png'});
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');assert.equal(await page.evaluate(()=>state.prefs.headerArtwork),'header-10');await page.locator('.header-artwork-image').evaluate(image=>image.decode());
  await page.locator('.header-artwork-swipe').press('ArrowRight');assert.equal(await page.evaluate(()=>state.prefs.headerArtwork),'swoosh');assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('exercise rest counts down in a stationary round button and signals once on completion',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();workoutEnsure().exercises.pull.rest=70;navigate(selected,'workout')});await page.locator('[data-workout-open=pull]').tap();
  assert.equal(await page.locator('.workout-heading,.workout-intro,.workout-timer').count(),0);
  const button=page.locator('.workout-rest-circle');await button.scrollIntoViewIfNeeded();
  const before=await button.boundingBox();assert.equal(before.width,before.height);assert.equal(before.width,150);
  assert.ok((await button.innerText()).includes('70 сек.'));await button.tap();assert.equal(await button.locator('strong').evaluate(el=>getComputedStyle(el).fontSize),'80px');assert.equal(await page.locator('.workout-timer').count(),0);assert.equal(await button.evaluate(el=>getComputedStyle(el).backgroundColor),'rgb(0, 0, 0)');
  const after=await button.boundingBox();assert.ok(Math.abs(after.y-before.y)<1,JSON.stringify({before,after}));assert.equal(await button.locator('#workout-timer-value').innerText(),'70');
  await page.evaluate(()=>{state.workout.timer.end=Date.now()+42000;workoutTick()});assert.equal(await button.locator('#workout-timer-value').innerText(),'42');
  await page.locator('[data-workout-add-time]').tap();assert.equal(await button.locator('#workout-timer-value').innerText(),'72');
  await page.evaluate(()=>{window.timerSignals=0;workoutSignal=()=>window.timerSignals++;state.workout.timer.end=Date.now()-1;workoutTick();workoutTick()});assert.equal(await page.evaluate(()=>timerSignals),1);assert.equal(await button.locator('#workout-timer-value').innerText(),'0');assert.equal(await button.locator('#workout-timer-label').isVisible(),true);assert.equal(await button.locator('#workout-timer-label').innerText(),'Отдых');
  await button.tap();await page.screenshot({path:'work/ui-evidence/workout-round-rest-137.png'});
  await page.locator('[data-workout-set="0"]').tap();assert.equal(await page.locator('.workout-rest-circle.running').count(),1);assert.equal(await page.locator('[data-workout-set="0"]').getAttribute('aria-pressed'),'true');
  await page.locator('[data-workout-stop-timer]').tap();assert.equal(await page.evaluate(()=>state.workout.timer),null);assert.ok((await button.innerText()).includes('Начать отдых'));assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

async function assertReadableControl(locator){
 const result=await locator.evaluate(el=>{const s=getComputedStyle(el),rgba=v=>{const a=v.match(/[\d.]+/g).map(Number);return[a[0],a[1],a[2],a[3]??1]};let bg=[0,0,0],alpha=0;for(let node=el;node&&alpha<1;node=node.parentElement){const c=rgba(getComputedStyle(node).backgroundColor);bg=bg.map((v,i)=>v+c[i]*c[3]*(1-alpha));alpha+=c[3]*(1-alpha)}bg=bg.map(v=>v+255*(1-alpha));const ink=rgba(s.color),fg=bg.map((v,i)=>ink[i]*ink[3]+v*(1-ink[3])),l=v=>v.map(n=>{n/=255;return n<=.04045?n/12.92:((n+.055)/1.055)**2.4}).reduce((a,n,i)=>a+n*[.2126,.7152,.0722][i],0),a=l(fg),b=l(bg);return {contrast:(Math.max(a,b)+.05)/(Math.min(a,b)+.05),ink:s.color,bg:s.backgroundColor}});
 assert.ok(result.contrast>=4.5,JSON.stringify(result));return result;
}
test('other themes use readable palette-matched controls and preserve calendar and exercise actions',async()=>{
 const {page,context,errors}=await open();
 try{
  for(const variant of ['ice','graphite','rhythm']){
   await page.evaluate(()=>{state.prefs.calendarDayNotes={}});
   for(const [section,selector] of [['calendar','#calendar-top-tools button'],['week','.toolbar .nav .btn'],['notes','.notes-tools .btn'],['workout','.workout-heading button'],['events','.events-tools .btn'],['savings','#savings-configure'],['wishes','.wishes-heading-actions .btn']]){
    await page.evaluate(({variant,section})=>{state.prefs.variant=variant;workoutActive=null;applyTheme();navigate('2026-11-09',section)},{variant,section});
    for(const button of await page.locator(selector).all()){const colors=await assertReadableControl(button);assert.notEqual(colors.bg,'rgb(251, 248, 255)');assert.equal(await button.evaluate(el=>el.getBoundingClientRect().height),36)}
   }
   await page.evaluate(()=>navigate('2026-11-09','calendar'));await holdCalendarDay(page,'2026-11-12');await page.locator('[data-calendar-icon=dumbbell]').tap();await assertReadableControl(page.locator('[data-calendar-icon=dumbbell]'));await assertReadableControl(page.locator('[data-icon-category=common]'));await assertReadableControl(page.locator('#calendar-photo-add'));
   await page.locator('#calendar-day-settings [type=submit]').tap();assert.equal(await page.locator('#cal-2026-11 [data-date="2026-11-12"] .calendar-day-icon').count(),1);
   await page.evaluate(()=>navigate(selected,'day'));await page.locator('#violet-add-task').tap();await assertReadableControl(page.locator('#violet-editor-done'));assert.equal(await page.locator('#violet-task-editor').evaluate(el=>getComputedStyle(el).backgroundColor),await page.locator('#violet-editor-text').evaluate(el=>getComputedStyle(el).backgroundColor));await page.locator('#violet-editor-close').tap();
   await page.evaluate(()=>navigate(selected,'workout'));await page.locator('[data-workout-open=pull]').tap();await assertReadableControl(page.locator('[data-workout-edit=pull]'));await page.locator('[data-workout-rest=pull]').tap();await assertReadableControl(page.locator('.workout-rest-circle'));await page.locator('[data-workout-stop-timer]').tap();
  }
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('palette correction stylesheet leaves Violet computed styles unchanged',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme()});
  for(const section of ['day','calendar','week','notes','workout','events','savings','wishes']){
   await page.evaluate(section=>navigate('2026-11-09',section),section);
   const styles=()=>page.evaluate(()=>[...document.querySelectorAll('button,input,select,.cal-cell,.tabs,.workout-card')].map(el=>{const s=getComputedStyle(el);return [s.color,s.backgroundColor,s.borderColor,s.boxShadow,s.fontSize,s.height,s.width]}));
   const before=await styles();await page.evaluate(()=>document.querySelector('link[href="theme-consistency.css"]').disabled=true);assert.deepEqual(await styles(),before,section);await page.evaluate(()=>document.querySelector('link[href="theme-consistency.css"]').disabled=false);
  }assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('all Photos albums swipe photos without filenames and support long-hold batch deletion',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(async()=>{state.prefs.variant='violet';state.mediaFolders=[{id:'photos-a',name:'Фото'},{id:'photos-b',name:'Календарь'}];applyTheme();
   for(let i=0;i<5;i++){const c=document.createElement('canvas');c.width=80;c.height=120;c.getContext('2d').fillRect(0,0,80,120);const blob=await new Promise(resolve=>c.toBlob(resolve));await mediaPut({id:'album-'+i,folder:i===4?'photos-b':'photos-a',name:'secret-file-'+i+'.png',type:'image/png',blob,created:i,calendarDate:i<3?'2026-11-12':null})}persist();mediaFolderActive='photos-a';navigate('2026-11-12','photos')});
  await page.locator('[data-media-preview]').first().waitFor();await page.locator('[data-media-preview="album-3"]').tap();assert.equal(await page.locator('#album-gallery-count').innerText(),'1 / 4');assert.equal((await page.locator('.media-viewer-head').innerText()).includes('secret-file'),false);
  const track=page.locator('#album-gallery-track'),box=await track.boundingBox(),cdp=await context.newCDPSession(page);await cdp.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:box.width*.85,y:box.y+box.height*.5}]});for(let i=1;i<=10;i++)await cdp.send('Input.dispatchTouchEvent',{type:'touchMove',touchPoints:[{x:box.width*(.85-.7*i/10),y:box.y+box.height*.5}]});await cdp.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});await cdp.detach();await page.waitForFunction(()=>document.querySelector('#album-gallery-count').textContent==='2 / 4');
  await page.locator('[data-media-viewer-close]').tap();assert.equal(await page.evaluate(()=>mediaFolderActive),'photos-a');assert.equal(await page.locator('[data-media-preview]').count(),4);
  const thumb=page.locator('[data-media-preview="album-3"]'),b=await thumb.boundingBox(),touch=await context.newCDPSession(page);await touch.send('Input.dispatchTouchEvent',{type:'touchStart',touchPoints:[{x:b.x+b.width/2,y:b.y+b.height/2}]});await page.waitForTimeout(600);await touch.send('Input.dispatchTouchEvent',{type:'touchEnd',touchPoints:[]});await touch.detach();
  await page.locator('#photo-select-files').tap();assert.equal(await page.locator('#album-selection-count').innerText(),'Выбрано: 1');assert.equal(await page.locator('#notes-media-viewer').count(),0);await page.locator('[data-media-preview="album-2"]').tap();assert.equal(await page.locator('#album-selection-count').innerText(),'Выбрано: 2');
  await page.locator('[data-album-select-all]').tap();assert.equal(await page.locator('#album-selection-count').innerText(),'Выбрано: 4');await page.locator('[data-album-select-all]').tap();assert.equal(await page.locator('#album-selection-count').innerText(),'Выбрано: 0');await page.locator('[data-media-preview="album-3"]').tap();await page.locator('[data-media-preview="album-2"]').tap();
  page.once('dialog',dialog=>dialog.dismiss());await page.locator('[data-album-delete]').tap();assert.equal(await page.evaluate(async()=>(await mediaQuery('photos-a')).length),4);assert.equal(await page.locator('#album-selection-count').innerText(),'Выбрано: 2');
  await page.screenshot({path:'work/ui-evidence/album-selection-144.png'});page.once('dialog',dialog=>dialog.accept());await page.locator('[data-album-delete]').tap();await page.waitForFunction(async()=>(await mediaQuery('photos-a')).length===2);await page.waitForFunction(()=>document.querySelectorAll('[data-media-preview]').length===2);assert.equal(await page.locator('#album-selection-bar').isVisible(),false);assert.equal(await page.evaluate(async()=>(await mediaQuery('photos-b')).length),1);
  await page.evaluate(()=>navigate('2026-11-12','calendar'));await page.waitForFunction(()=>document.querySelector('#cal-2026-11 [data-date="2026-11-12"] .calendar-photo-badge small')?.textContent==='2');
  await page.evaluate(()=>{mediaFolderActive='photos-b';navigate(selected,'photos')});await page.locator('[data-media-preview="album-4"]').tap();assert.equal(await page.locator('#album-gallery-count').innerText(),'1 / 1');await page.locator('[data-media-viewer-close]').tap();
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');assert.equal(await page.evaluate(async()=>(await mediaQuery('photos-a')).length),2);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Photos is separate from Notes, retains old albums and can be the startup section',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.mediaFolders=[{id:'legacy-photos',name:'Старый альбом'}];state.notes=[{id:'text-note',title:'Моя заметка',text:'Текст сохранён',created:new Date().toISOString(),updated:new Date().toISOString()}];state.prefs.variant='violet';applyTheme();persist();navigate(selected,'notes')});
  assert.equal(await page.locator('[data-note-open=text-note]').count(),1);assert.equal(await page.locator('.notes-media-folders,[data-media-new-folder]').count(),0);
  await page.locator('#ice-add').tap();await page.locator('[data-more-menu=photos]').tap();assert.equal(await page.evaluate(()=>tab),'photos');assert.equal(await page.locator('[data-media-folder-open=legacy-photos]').count(),1);assert.equal(await page.locator('[data-note-open]').count(),0);
  await page.evaluate(()=>{state.prefs.mainMenu=['photos','calendar','notes'];persist();render()});assert.equal(await page.locator('.tabs [data-tab=photos] svg').count(),1);await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');assert.equal(await page.evaluate(()=>tab),'photos');assert.equal(await page.locator('[data-media-folder-open=legacy-photos]').count(),1);
  await page.locator('#ice-add').tap();assert.equal(await page.locator('[data-more-menu=photos]').count(),0);await page.locator('[data-close="ice-menu-dialog"]').tap();await page.locator('.tabs [data-tab=notes]').tap();assert.equal(await page.locator('[data-note-open=text-note]').count(),1);assert.equal(await page.locator('[data-media-folder-open]').count(),0);
  await page.evaluate(()=>navigate('2026-11-09','calendar'));await holdCalendarDay(page,'2026-11-12');assert.ok((await page.locator('.calendar-photo-section').innerText()).includes('Фото → Календарь'));assert.equal((await page.locator('.calendar-photo-section').innerText()).includes('Заметки'),false);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Photos album accepts multiple originals in a single upload and retains them after reload',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.mediaFolders=[{id:'multi-upload',name:'Несколько фото'}];persist();mediaFolderActive='multi-upload';navigate(selected,'photos')});
  const png=Buffer.from(await page.evaluate(()=>{const c=document.createElement('canvas');c.width=12;c.height=20;return c.toDataURL().split(',')[1]}),'base64');
  assert.equal(await page.locator('#notes-media-picker').getAttribute('multiple'),'');
  await page.locator('#notes-media-picker').setInputFiles([1,2,3].map(i=>({name:'photo-'+i+'.png',mimeType:'image/png',buffer:png})));
  await page.waitForFunction(()=>document.querySelectorAll('[data-media-preview]').length===3);
  const stored=await page.evaluate(async()=>Promise.all((await mediaQuery('multi-upload')).map(async item=>({name:item.name,bytes:Array.from(new Uint8Array(await item.blob.arrayBuffer()))}))));assert.equal(stored.length,3);assert.deepEqual(stored.map(x=>x.name).sort(),['photo-1.png','photo-2.png','photo-3.png']);for(const item of stored)assert.deepEqual(Buffer.from(item.bytes),png);
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');assert.equal(await page.evaluate(async()=>(await mediaQuery('multi-upload')).length),3);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

async function tapHiddenAlbum(page){await page.touchscreen.tap(190,440);await page.waitForTimeout(90);await page.touchscreen.tap(190,440);await page.waitForTimeout(90);await page.touchscreen.tap(190,440)}
test('three taps reveal and hide the hidden album, preserving originals and hiding move destinations',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();navigate(selected,'photos')});assert.equal(await page.locator('[data-album-id]').count(),0);
  await tapHiddenAlbum(page);await page.waitForFunction(()=>photosHiddenVisible);const folder=await page.evaluate(()=>mediaFolderList().find(f=>f.hidden).id);assert.equal(await page.locator('[data-album-id="'+folder+'"]').count(),1);
  await page.locator('[data-media-folder-open="'+folder+'"]').tap();const png=Buffer.from(await page.evaluate(()=>{const c=document.createElement('canvas');c.width=12;c.height=20;return c.toDataURL().split(',')[1]}),'base64');await page.locator('#notes-media-picker').setInputFiles([{name:'one.png',mimeType:'image/png',buffer:png},{name:'two.png',mimeType:'image/png',buffer:png}]);await page.waitForFunction(()=>document.querySelectorAll('[data-media-preview]').length===2);await page.locator('[data-media-preview]').first().tap();assert.equal(await page.locator('#album-gallery-count').innerText(),'1 / 2');await page.locator('[data-media-viewer-close]').tap();await page.locator('[data-media-back]').tap();
  await tapHiddenAlbum(page);await page.waitForFunction(()=>!photosHiddenVisible);assert.equal(await page.locator('[data-album-id="'+folder+'"]').count(),0);assert.equal(await page.evaluate(id=>mediaVisibleFolders().some(f=>f.id===id),folder),false);
  await tapHiddenAlbum(page);await page.waitForFunction(()=>photosHiddenVisible);await page.waitForFunction(id=>document.querySelector('[data-album-id="'+id+'"] .notes-album-count')?.textContent==='2',folder);await page.evaluate(()=>navigate(selected,'notes'));assert.equal(await page.evaluate(()=>photosHiddenVisible),false);
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');await page.evaluate(()=>navigate(selected,'photos'));assert.equal(await page.locator('[data-album-id="'+folder+'"]').count(),0);const records=await page.evaluate(async id=>Promise.all((await mediaQuery(id)).map(async x=>Array.from(new Uint8Array(await x.blob.arrayBuffer())))),folder);assert.equal(records.length,2);for(const bytes of records)assert.deepEqual(Buffer.from(bytes),png);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('single and double taps do not reveal the hidden folder',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>navigate(selected,'photos'));await page.touchscreen.tap(190,440);assert.equal(await page.evaluate(()=>photosHiddenVisible),false);await page.waitForTimeout(600);await page.touchscreen.tap(190,440);await page.waitForTimeout(90);await page.touchscreen.tap(190,440);assert.equal(await page.evaluate(()=>photosHiddenVisible),false);await page.waitForTimeout(600);
  await tapHiddenAlbum(page);assert.equal(await page.evaluate(()=>photosHiddenVisible),true);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('hidden album appears last without moving other albums or resetting scroll',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.mediaFolders=Array.from({length:20},(_,i)=>({id:'visible-'+i,name:'Альбом '+i}));navigate(selected,'photos')});
  await page.addStyleTag({content:'.notes-media-folder-grid::after{content:"";grid-column:1/-1;height:300px}'});await page.locator('#view').evaluate(el=>el.scrollTop=el.scrollHeight);
  const layout=()=>page.locator('[data-album-id]').evaluateAll(els=>els.filter(el=>el.dataset.albumId.startsWith('visible-')).map(el=>{const r=el.getBoundingClientRect();return {id:el.dataset.albumId,x:r.x,y:r.y}}));const before=await layout(),scroll=await page.locator('#view').evaluate(el=>el.scrollTop);
  async function triple(){for(let i=0;i<3;i++){await page.touchscreen.tap(190,600);await page.waitForTimeout(80)}}
  await triple();assert.equal(await page.evaluate(()=>photosHiddenVisible),true);const last=await page.locator('[data-album-id]').last().getAttribute('data-album-id');assert.equal(await page.evaluate(id=>mediaFolderList().find(f=>f.id===id).hidden,last),true);assert.equal(await page.locator('#view').evaluate(el=>el.scrollTop),scroll);assert.deepEqual(await layout(),before);
  await triple();assert.equal(await page.evaluate(()=>photosHiddenVisible),false);assert.deepEqual(await layout(),before);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('calendar numbers sit at top right with reminder bell beside them in every theme',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.reminders=[{id:'header-bell',title:'Врач',date:'2026-11-12',time:'10:00',repeat:'none',days:[],lead:0,enabled:true}];state.prefs.calendarDayNotes={'2026-11-12':{text:'Важное дело',icons:['hospital']}}});
  for(const variant of Object.keys(palettes)){
   await page.evaluate(variant=>{state.prefs.variant=variant;applyTheme();navigate('2026-11-12','calendar')},variant);
   const layout=await page.locator('#cal-2026-11 [data-date="2026-11-12"]').evaluate(el=>{const cell=el.getBoundingClientRect(),number=el.querySelector('.calendar-date-number').getBoundingClientRect(),bell=el.querySelector('.cal-reminder').getBoundingClientRect(),text=el.querySelector('.calendar-day-text').getBoundingClientRect();return {right:cell.right-number.right,top:number.top-cell.top,centers:Math.abs((number.top+number.bottom-bell.top-bell.bottom)/2),bellRight:bell.right,numberLeft:number.left,textTop:text.top,headerBottom:number.bottom}});
   assert.ok(layout.right>=4&&layout.right<=8,JSON.stringify(layout));assert.ok(layout.top>=0&&layout.top<=4);assert.ok(layout.centers<1);assert.ok(layout.bellRight<layout.numberLeft);assert.ok(layout.textTop>=layout.headerBottom);assert.equal(await page.locator('#cal-2026-11 [data-date="2026-11-13"] .cal-reminder').count(),0);
  }
  await page.screenshot({path:'work/ui-evidence/calendar-right-corner-155.png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('calendar day text uses all lines without ellipsis, with or without icons',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();const text='Больница утром потом магазин и прогулка вечером после работы';state.prefs.calendarDayNotes={'2026-11-12':{text,icons:[]},'2026-11-13':{text,icons:['hospital']}};navigate('2026-11-12','calendar')});
  for(const day of ['12','13']){const layout=await page.locator('#cal-2026-11 [data-date="2026-11-'+day+'"] .calendar-day-text').evaluate(el=>{const b=el.getBoundingClientRect(),cell=el.closest('.cal-cell').getBoundingClientRect(),s=getComputedStyle(el);return {height:b.height,scroll:el.scrollHeight,client:el.clientHeight,bottom:b.bottom,cellBottom:cell.bottom,clamp:s.webkitLineClamp}});assert.ok(layout.height>36,JSON.stringify(layout));assert.ok(layout.scroll<=layout.client+1,JSON.stringify(layout));assert.ok(layout.bottom<=layout.cellBottom-5,JSON.stringify(layout));assert.equal(layout.clamp,'none');}
  await page.screenshot({path:'work/ui-evidence/calendar-full-text-157.png'});
  await page.locator('#cal-2026-11 [data-date="2026-11-15"]').screenshot({path:'work/ui-evidence/calendar-date-inset-157.png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

async function enterBetting(page){await page.locator('#ice-add').tap();assert.equal(await page.locator('[data-more-menu=betting]').count(),0);await page.locator('[data-more-menu=calculator]').tap();const screen=page.locator('#calculator-dialog .calc-screen');await screen.tap();await screen.tap();await screen.tap();assert.equal(await page.evaluate(()=>tab),'betting')}
async function confirmBet(page,slot,status,odds){const form=page.locator('[data-betting-result='+slot+']');await form.locator('[name=status]').selectOption(status);if(odds!==undefined)await form.locator('[name=odds]').fill(odds);page.once('dialog',dialog=>dialog.accept());await form.locator('[type=submit]').tap()}
test('betting updates the bank immediately, fixes both stakes, and shows tomorrow only after the second result',async()=>{
 const {page,context,errors}=await open();
 try{
  await enterBetting(page);await page.locator('#betting-setup [name=bank]').fill('10000');await page.locator('#betting-setup [type=submit]').tap();assert.equal(await page.locator('#betting-next').count(),0);assert.equal(await page.locator('[data-betting-result=day] [type=submit]').isDisabled(),true);
  await confirmBet(page,'night','win','2,00');assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).bank),1100000);assert.match(await page.locator('#betting-balance').innerText(),/11\s?000/);assert.equal(await page.locator('#betting-next').count(),0);assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).current.stake),100000);assert.equal(await page.locator('[data-betting-result=night]').count(),0);
  await confirmBet(page,'day','skip');assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).nextStake),110000);assert.equal(await page.locator('#betting-next').isVisible(),true);assert.equal(await page.locator('[data-betting-result]').count(),0);
  const saved=await page.evaluate(()=>JSON.stringify(state.betting));await page.locator('[data-betting-history]').tap();assert.equal(await page.locator('.betting-history-result').count(),2);await page.locator('[data-betting-history]').tap();assert.equal(await page.evaluate(()=>JSON.stringify(state.betting)),saved);
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');await enterBetting(page);assert.equal(await page.evaluate(()=>JSON.stringify(state.betting)),saved);assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).bank),1100000);
  const next=await page.evaluate(()=>addDays(BettingCore.read(state.betting).current.date,1));await page.clock.install({time:new Date(next+'T12:00:00Z')});await page.evaluate(()=>renderBetting());await page.locator('[data-betting-open]').tap();const current=await page.evaluate(()=>BettingCore.read(state.betting).current);assert.equal(current.date,next);assert.equal(current.stake,110000);assert.equal(current.night,null);assert.equal(await page.locator('#betting-next').count(),0);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('betting operations and actual odds recalculate the bank without editing fixed stakes',async()=>{
 const {page,context,errors}=await open();
 try{
  await enterBetting(page);await page.locator('#betting-setup [name=bank]').fill('10000');await page.locator('#betting-setup [type=submit]').tap();
  const form=page.locator('[data-betting-result=night]');await form.locator('[name=odds]').fill('1,8');page.once('dialog',dialog=>dialog.dismiss());await form.locator('[type=submit]').tap();assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).bank),1000000);assert.equal(await form.count(),1);
  await confirmBet(page,'night','win','1,8');assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).bank),1080000);
  await page.locator('[data-betting-operation=deposit]').tap();await page.locator('#betting-bank-form [name=amount]').fill('500');await page.locator('#betting-bank-form [type=submit]').tap();assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).bank),1130000);assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).current.stake),100000);assert.equal(await page.locator('#betting-next').count(),0);
  await confirmBet(page,'day','win','2');assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).bank),1230000);assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).nextStake),123000);
  await page.locator('[data-betting-operation=withdraw]').tap();await page.locator('#betting-bank-form [name=amount]').fill('20000');await page.locator('#betting-bank-form [type=submit]').tap();assert.equal(await page.locator('#betting-operation-error').isVisible(),true);assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).bank),1230000);await page.locator('#betting-bank-form [name=amount]').fill('300');await page.locator('#betting-bank-form [type=submit]').tap();assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).bank),1200000);
  await page.locator('[data-betting-operation=correction]').tap();await page.locator('#betting-bank-form [name=amount]').fill('12050,50');await page.locator('#betting-bank-form [type=submit]').tap();assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).bank),1205050);assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).nextStake),120500);assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).current.stake),100000);
  await page.screenshot({path:'work/ui-evidence/betting-calculator-159.png'});assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('betting forms are readable in all themes and invalid odds do not change the ledger',async()=>{
 const {page,context,errors}=await open();
 try{
  for(const variant of Object.keys(palettes)){
   await page.evaluate(variant=>{state.prefs.variant=variant;applyTheme();navigate(selected,'betting')},variant);
   if(!await page.evaluate(()=>!!state.betting)){await page.locator('#betting-setup [name=bank]').fill('10000');await page.locator('#betting-setup [type=submit]').tap()}
   await assertReadableControl(page.locator('[data-betting-operation=correction]'));await assertReadableControl(page.locator('[data-betting-result=night] [type=submit]'));
   await page.screenshot({path:'work/ui-evidence/betting-'+variant+'-159.png'});
  }
  const before=await page.evaluate(()=>JSON.stringify(state.betting));const form=page.locator('[data-betting-result=night]');await form.locator('[name=odds]').fill('0,5');await form.locator('[type=submit]').tap();assert.equal(await form.locator('[data-betting-form-error]').isVisible(),true);assert.equal(await page.evaluate(()=>JSON.stringify(state.betting)),before);
  await confirmBet(page,'night','return');assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).bank),1000000);await confirmBet(page,'day','loss');assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).bank),900000);assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).nextStake),90000);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('betting compact completed day fits and full reset requires confirmation and persists',async()=>{
 const {page,context,errors}=await open();try{
  await page.setViewportSize({width:360,height:770});
  await page.evaluate(()=>{state.prefs.variant='violet';applyTheme();state.betting=BettingCore.create(1000000,iso());state.betting=BettingCore.settle(state.betting,'night','win',2000000);state.betting=BettingCore.settle(state.betting,'day','win',1500000);persist();navigate(selected,'betting');$('view').scrollTop=0});
  assert.equal(await page.locator('.betting-heading h1').count(),0);
  assert.equal(await page.evaluate(()=>document.querySelector('.betting-day-total').getBoundingClientRect().bottom<=document.querySelector('.tabs').getBoundingClientRect().top),true);
  await page.screenshot({path:'work/ui-evidence/betting-compact-violet-160.png'});
  await page.locator('[data-betting-history]').tap();page.once('dialog',d=>d.dismiss());await page.locator('[data-betting-reset]').tap();assert.equal(await page.evaluate(()=>BettingCore.read(state.betting).bank),1150000);
  page.once('dialog',d=>d.accept());await page.locator('[data-betting-reset]').tap();assert.equal(await page.locator('#betting-setup').count(),1);assert.equal(await page.evaluate(()=>state.betting??null),null);
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');await enterBetting(page);assert.equal(await page.locator('#betting-setup').count(),1);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('betting hidden calculator entry ignores keys and preserves data on return',async()=>{
 const {page,context,errors}=await open();try{
  await page.evaluate(()=>{state.prefs.moreMenuOrder=['betting','calculator'];persist()});
  await page.locator('#ice-add').tap();assert.equal(await page.locator('[data-more-menu=betting]').count(),0);await page.locator('[data-more-menu=calculator]').tap();
  const key=page.locator('#calculator-dialog [data-calc-key="7"]');await key.tap();await key.tap();await key.tap();assert.equal(await page.locator('#calculator-dialog').evaluate(d=>d.open),true);assert.notEqual(await page.evaluate(()=>tab),'betting');
  const screen=page.locator('#calculator-dialog .calc-screen');await screen.tap();await screen.tap();assert.notEqual(await page.evaluate(()=>tab),'betting');await screen.tap();assert.equal(await page.evaluate(()=>tab),'betting');
  await page.locator('#betting-setup [name=bank]').fill('10000');await page.locator('#betting-setup [type=submit]').tap();const before=await page.evaluate(()=>JSON.stringify(state.betting));
  await page.locator('[data-work-calculator]').tap();assert.equal(await page.locator('#calculator-dialog').evaluate(d=>d.open),true);await screen.tap();await screen.tap();await screen.tap();assert.equal(await page.evaluate(()=>JSON.stringify(state.betting)),before);assert.deepEqual(errors,[]);
 }finally{await context.close()}
});


test('legacy work reset keeps violet theme and notes after relaunch',async()=>{
 const {page,context,errors}=await open();try{
  await page.evaluate(()=>{state.prefs.variant='violet';state.prefs.workTrialReset160=true;state.betting=null;state.days[iso()]=blank();state.days[iso()][0].text='Сохранённое дело';applyTheme();persist()});
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');
  assert.equal(await page.evaluate(()=>state.prefs.variant),'violet');assert.equal(await page.evaluate(()=>state.days[iso()][0].text),'Сохранённое дело');assert.deepEqual(errors,[]);
 }finally{await context.close()}
});


test('fresh install defaults to violet while blue header stays centered',async()=>{
 const {page,context,errors}=await open();try{
  assert.equal(await page.evaluate(()=>state.prefs.variant),'violet');
  await page.evaluate(()=>{state.prefs.variant='ice';applyTheme();render();persist()});
  const aligned=await page.evaluate(()=>{const a=document.querySelector('.ice-tribute').getBoundingClientRect(),b=document.querySelector('.ice-tupac-photo').getBoundingClientRect();return Math.abs((a.left+a.right)-(b.left+b.right))<2&&Math.abs(a.width-b.width)<2});assert.equal(aligned,true);
  await page.screenshot({path:'work/ui-evidence/blue-header-163.png'});
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');assert.equal(await page.evaluate(()=>state.prefs.variant),'ice');assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 197 hour tap, midnight and independent calendars survive restart',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>navigate(selected,'day'));
  for(const [h,end] of [[15,'16:00'],[23,'00:00']]){
   const axis=page.locator('.violet-event-axis time').nth(h);
   await axis.tap({force:true});
   assert.equal(await page.inputValue('#violet-editor-start'),h+':00');
   assert.equal(await page.inputValue('#violet-editor-end'),end);
   await page.fill('#violet-editor-text','Запись '+h);await page.tap('#violet-editor-done');
   await page.waitForSelector('#violet-task-editor',{state:'hidden'});
  }
  await page.evaluate(()=>{state.prefs.calendarDayNotes={[selected]:{text:'Личное',icons:[]}};navigate(selected,'calendar')});
  await page.tap('#calendar-switch');await page.tap('#cal-create');await page.fill('#calendar-list input','Рабочий');await page.tap('#calendar-list [type=submit]');
  assert.deepEqual(await page.evaluate(()=>[state.calendarName,occupied(selected),!!state.prefs.calendarDayNotes]),['Рабочий',0,false]);
  await page.tap('#calendar-schedule-open');await page.evaluate(()=>document.querySelector('#calendar-schedule-dialog form').requestSubmit());
  assert.equal(await page.evaluate(()=>!!state.prefs.calendarSchedule),true);
  await page.reload();await page.evaluate(()=>navigate(selected,'calendar'));
  await page.tap('#calendar-switch');await page.locator('#calendar-list').getByText('Основной',{exact:true}).tap();
  assert.deepEqual(await page.evaluate(()=>[occupied(selected),!!state.prefs.calendarSchedule,state.prefs.calendarDayNotes[selected].text,slots().filter(r=>r.text).map(violetTaskEnd)]),[2,false,'Личное',['16:00','24:00']]);
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('Planner 197 creates additional hidden folders and tracks Wade steps',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>navigate(selected,'photos'));await tapHiddenAlbum(page);
  await page.tap('[data-media-new-folder]');await page.fill('#media-folder-name','Архив');await page.tap('[data-media-action=create-save]');
  assert.equal(await page.evaluate(()=>mediaFolderList().filter(f=>f.hidden).length),2);
  await page.evaluate(()=>navigate(selected,'workout'));
  await page.tap('[data-wade-home=enter]');assert.equal(await page.locator('[data-workout-open^=wade]').count(),6);
  await page.tap('[data-workout-open=wadePush]');await page.selectOption('#wd-stage','1');await page.tap('[data-wade-level="1"]');
  await page.tap('[data-workout-set="0"]');await page.tap('[data-workout-set="1"]');await page.tap('[data-workout-finish]');
  await page.reload();await page.evaluate(()=>navigate(selected,'photos'));
  assert.equal(await page.locator('[data-album-id]').count(),0);
  assert.deepEqual(await page.evaluate(()=>[state.workout.history[0].exercise,state.workout.exercises.wadePush.stage]),['wadePush',1]);
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 198 batches note typing, saves on pause and on navigation',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{navigate(selected,'notes');addNote();window.writes=0;const save=persist;persist=()=>{writes++;return save()}});
  const result=await page.evaluate(()=>{
   const editor=$('note-rich');
   for(let i=1;i<=200;i++){
    editor.textContent='я'.repeat(i<=120?i:240-i);
    editor.dispatchEvent(new InputEvent('input',{bubbles:true}));
   }
   const during=writes;onPlannerPause();
   return [during,writes,JSON.parse(localStorage.getItem(KEY)).notes[0].text.length];
  });
  assert.deepEqual(result,[0,1,40]);
  await page.fill('#note-rich','после удаления');
  await page.evaluate(()=>navigate(selected,'calendar'));await page.reload();
  assert.equal(await page.evaluate(()=>state.notes[0].text),'после удаления');
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 199 Wade standards, holds, side counts, progress and reload',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>navigate(selected,'workout'));await page.tap('[data-wade-home=enter]');
  await page.selectOption('#wd-week','2');
  assert.equal(await page.locator('.wd-day').count(),6);
  assert.equal(await page.evaluate(()=>wadeKeys.flatMap(k=>WADE[k][1].flatMap((step,i)=>[0,1,2].map(level=>{
   const reps=wadeReps(k,{stage:i,level});return reps.length&&reps.every(x=>Number.isInteger(x)&&x>0)
  }))).filter(Boolean).length),180);
  await page.tap('[data-workout-open=wadePush]');
  assert.deepEqual(await page.locator('.wd-goals strong').allTextContents(),['1 × 10','2 × 25','3 × 50']);
  await page.tap('[data-wade-level="2"]');
  for(let i=0;i<3;i++)await page.tap('[data-workout-set="'+i+'"]');
  await page.tap('[data-workout-finish]');await page.tap('[data-wade-next]');
  assert.equal(await page.inputValue('#wd-stage'),'1');
  await page.selectOption('#wd-stage','6');await page.fill('#wd-n0','3');await page.tap('[data-workout-set="0"]');
  assert.equal(await page.locator('.wd-set').count(),2);assert.ok(await page.isDisabled('#wd-stage'));
  await page.reload();await page.evaluate(()=>{navigate(selected,'workout');window.openWorkout()});
  assert.equal(await page.inputValue('#wd-n0'),'3');await page.tap('[data-workout-set="1"]');await page.tap('[data-workout-finish]');
  assert.equal(await page.locator('[data-wade-next]').count(),0);
  await page.tap('[data-workout-back]');await page.tap('[data-workout-open=wadeStand]');
  assert.deepEqual(await page.locator('.wd-goals strong').allTextContents(),['30 с','60 с','120 с']);
  await page.tap('#wd-hold');assert.match(await page.innerText('#wd-hold'),/Остановить/);
  await page.evaluate(()=>{holdUntil=Date.now()-1;workoutTick()});assert.match(await page.innerText('#wd-hold'),/Время вышло/);
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('Planner 199 today stays marked when another day is chosen in all themes',async()=>{
 const {page,context,errors}=await open();
 try{
  for(const fill of ['none','black'])for(const color of ['silver','plum','aurora','indigo','violet']){
   const marker=await page.evaluate(({color,fill})=>{
    state.prefs.colorTheme=color;applyTheme();state.iceMarks.days[iso()]=fill;navigate(iso(),'calendar');
    const before=document.querySelector('.cal-cell[aria-current=date]');
    tapCalendarDate(addDays(iso(),1),performance.now());
    const badge=getComputedStyle(before.querySelector('.calendar-date-number'));
    return [getComputedStyle(before).outlineWidth,getComputedStyle(before).outlineColor,badge.backgroundColor,badge.color,before.classList.contains('chosen')];
   },{color,fill});
   assert.deepEqual(marker,['3px','rgb(0, 0, 0)','rgb(0, 0, 0)','rgb(255, 255, 255)',false]);
  }
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 202 empty albums find previous storage without replacing existing IDs or revealing hidden files',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(async()=>{
   state.mediaFolders=[{id:'one',name:'Поездка'},{id:'private',hidden:true,name:'Тайная'}];
   const photo=await (await fetch(document.createElement('canvas').toDataURL())).blob();
   for(const [id,folder] of [['visible','one'],['existing','one'],['secret','private'],['unrelated','gone']]){
    await mediaPut({id,folder,name:id+'.png',type:photo.type,blob:photo,created:9});
   }
   state.prefs.mediaDatabase='dayplan-media-restored-empty';
   persist();navigate(selected,'photos');
  });
  await page.waitForFunction(()=>document.querySelector('.notes-album-count')?.textContent==='0');
  await page.tap('#album-find');await page.waitForSelector('#album-restore:visible');
  assert.equal(await page.locator('#album-search label').count(),1);
  assert.match(await page.innerText('#album-search'),/Поездка · 2/);
  assert.equal(await page.evaluate(async()=>(await mediaQuery()).length),0);
  await page.evaluate(()=>mediaPut({id:'existing',folder:'one',name:'keep.png',type:'image/png',blob:new Blob(['keep']),created:10}));
  await page.tap('#album-restore');
  await page.waitForFunction(()=>document.querySelector('#album-search [role=status]').textContent.includes('Возвращено: 1'));
  await page.tap('#album-search [aria-label=Закрыть]');
  await page.reload();await page.evaluate(()=>navigate(selected,'photos'));
  assert.deepEqual(await page.evaluate(async()=>{const rows=await mediaQuery();return [rows.length,await rows.find(r=>r.id==='existing').blob.text(),rows.find(r=>r.id==='visible').name]}),[2,'keep','visible.png']);
  await tapHiddenAlbum(page);await page.tap('#album-find');
  await page.waitForSelector('#album-restore:visible');assert.match(await page.innerText('#album-search'),/Тайная · 1/);
  await page.tap('#album-restore');await page.waitForFunction(()=>document.querySelector('#album-search [role=status]').textContent.includes('Возвращено: 1'));
  assert.equal(await page.evaluate(async()=>(await mediaQuery()).length),3);
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 203 compact routine, edits, copy, clear and hour picker survive navigation',async()=>{
 const {page,context,errors}=await open();
 try{
  assert.equal(await page.locator('#agenda .violet-event-card time').count(),16);
  assert.equal(await page.locator('.ice-hero').count(),0);
  assert.match(await page.locator('#agenda').innerText(),/💰 Работа/);
  await page.click('[data-violet-open="0"]');
  await page.fill('#violet-editor-text','работа');
  assert.equal(await page.textContent('#agenda-symbol'),'💰');
  await page.fill('#violet-editor-text','Тренировка');
  assert.equal(await page.textContent('#agenda-symbol'),'💪');
  await page.fill('#violet-editor-text','✨ Работа');
  assert.equal(await page.textContent('#agenda-symbol'),'');
  await page.fill('#violet-editor-text','Мой подъём');
  await page.click('#violet-editor-done');
  await page.reload();await page.waitForSelector('#agenda');
  assert.match(await page.locator('#agenda').innerText(),/Мой подъём/);
  assert.ok(await page.evaluate(()=>copyDay(selected,addDays(selected,1))));
  page.on('dialog',d=>d.accept());
  await page.click('#clear-day-open');
  await page.reload();await page.waitForSelector('#agenda');
  assert.equal(await page.locator('#agenda .violet-event-card time').count(),0);
  await page.click('[data-hour="15"]');
  assert.equal(await page.inputValue('#violet-editor-start'),'15:00');
  assert.equal(await page.inputValue('#violet-editor-end'),'16:00');
  await page.click('[data-min="30"]');
  assert.equal(await page.inputValue('#violet-editor-end'),'15:30');
  await page.click('#violet-editor-close');
  await page.evaluate(()=>navigate(addDays(selected,1),'day'));
  assert.match(await page.locator('#agenda').innerText(),/Мой подъём/);
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 204 free time to work updates in place, empty hours remain a list',async()=>{
 const {page,context,errors}=await open();
 try{
  const row=page.locator('[data-violet-open="13"]');
  assert.equal(await page.locator('#agenda-template,.agenda-caption').count(),0);
  await page.evaluate(()=>navigate(addDays(selected,2),'day'));
  assert.equal(await page.locator('.agenda-free').count(),24);
  await page.evaluate(()=>navigate(iso(),'day'));
  await row.scrollIntoViewIfNeeded();
  await page.evaluate(()=>{window.originalPaper=$('agenda');window.oldY=originalPaper.scrollTop;window.commits=0;const save=persist;persist=()=>{commits++;return save()}});
  await row.click();
  const field=page.locator('#violet-editor-text');
  await field.fill('');await field.pressSequentially('работа');
  assert.equal(await page.evaluate(()=>commits),0);
  await page.click('#violet-editor-done');
  assert.match(await row.textContent(),/💰 работа/);
  assert.ok(await page.evaluate(()=>originalPaper===$('agenda')&&originalPaper.scrollTop===oldY&&commits===1));
  page.on('dialog',d=>d.accept());await page.click('#clear-day-open');
  assert.equal(await page.locator('.agenda-free').count(),24);
  await page.click('[data-hour="15"]');await field.fill('Работа');
  await page.click('#violet-editor-done');
  assert.equal(await page.locator('.agenda-free').count(),23);
  assert.equal(await page.locator('.violet-event-card time').textContent(),'15:00–16:00');
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 205 green task and theme changes keep selection, position and data',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{
   window.paperBefore=$('agenda');paperBefore.scrollTop=325;
   window.workBefore=document.querySelector('[data-violet-open="4"]');
   workBefore.style.transform='translateX(-168px)';
   workBefore.parentElement.classList.add('revealed');
   document.querySelector('[data-color-open="4"]').click();
  });
  await page.locator('[data-pick-color="green"]').tap({timeout:15000});
  const dialogs=[];
  page.on('dialog',d=>{dialogs.push(d.message());d.dismiss()});
  await page.tap('#clear-day-open');
  assert.deepEqual(dialogs,[]);
  assert.equal(await page.evaluate(()=>workBefore.style.transform),'');
  assert.ok(await page.evaluate(()=>paperBefore===$('agenda')&&workBefore.isConnected&&slots()[4].color==='green'));
  assert.equal(await page.evaluate(()=>getComputedStyle(workBefore).backgroundColor),'rgb(178, 245, 34)');
  await page.evaluate(()=>{renderThemePicker();window.thumb=document.querySelector('[data-theme-variant=silver] img')});
  for(const name of ['silver','rhythm','violet','silver']){
   const result=await page.evaluate(name=>{
    document.querySelector('[data-theme-variant="'+name+'"]').click();
    return [document.body.dataset.colorTheme||document.body.dataset.variant,thumb.isConnected,document.querySelector('[data-theme-variant][aria-pressed=true]').dataset.themeVariant,$('agenda').scrollTop];
   },name);
   assert.deepEqual(result,[name,true,name,325]);
  }
  await page.reload();await page.waitForSelector('#agenda');
  assert.deepEqual(await page.evaluate(()=>[slots()[4].color,slots()[4].text,state.prefs.colorTheme]),['green','Работа','silver']);
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 206 elapsed intervals update at their end and midnight without rebuilding',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.clock.install({time:new Date('2027-01-08T14:59:55+03:00')});
  await page.evaluate(()=>{
   selected=iso();const rows=ensureHourlyDay();
   rows[0]={text:'Работа',time:'14:00',endTime:'15:00',color:'none'};
   render();window.originalAgenda=$('agenda');
  });
  const task=page.locator('#agenda .violet-event-wrap').first();
  assert.equal(await task.evaluate(el=>el.classList.contains('elapsed')),false);
  assert.equal(await page.locator('#agenda [data-hour="13"].elapsed').count(),1);
  await page.clock.fastForward(6000);
  assert.equal(await task.evaluate(el=>getComputedStyle(el).opacity),'0.39');
  assert.equal(await page.locator('[data-hour="15"].elapsed').count(),0);
  assert.ok(await page.evaluate(()=>$('agenda')===originalAgenda));
  await page.clock.fastForward(9*3600000);
  assert.equal(await page.locator('#agenda [data-end-minute]:not(.elapsed)').count(),0);
  await page.evaluate(()=>navigate(addDays(iso(),1),'day'));
  assert.equal(await page.locator('#agenda .elapsed').count(),0);
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 206 date strip and month metrics match Violet in every theme',async()=>{
 const {page,context,errors}=await open();
 try{
  for(const width of [320,393,480]){
   await page.setViewportSize({width,height:851});
   let reference;
   for(const id of ['violet','ice','graphite','rhythm','aurora','indigo','silver']){
    const metrics=await page.evaluate(async id=>{
     renderThemePicker();document.querySelector('[data-theme-variant="'+id+'"]').click();
     const result={};
     for(const [section,selectors] of [
      ['day',['#agenda-bar span','.home-date-strip','.home-date-strip button[aria-current]','.home-date-strip button[aria-current] strong','.home-date-strip button[aria-current] span','.home-date-strip button:not([aria-current]) strong']],
      ['calendar',['.calendar-month','.calendar-month h2','.cal-grid','.weekday','.cal-cell:not(.outside)','.cal-cell:not(.outside) .calendar-date-number','.cal-cell.chosen .calendar-date-number']]
     ]){
      navigate('2026-11-11',section);await document.fonts.ready;
      for(const selector of selectors){
       const el=document.querySelector(selector);if(!el)throw Error(selector);
       const c=getComputedStyle(el),b=el.getBoundingClientRect();
       result[selector]=[b.width,b.height,c.fontSize,c.fontFamily,c.fontWeight,c.lineHeight,c.padding,c.gap,c.borderRadius,c.justifyContent];
      }
     }
     return result;
    },id);
    if(!reference)reference=metrics;else assert.deepEqual(metrics,reference,id+' at '+width);
   }
  }
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 207 theme surfaces, controls and framed Plum dates',async()=>{
 const {page,context,errors}=await open();
 try{
  let reference;
  for(const id of ['violet','plum','silver','indigo','aurora','graphite','rhythm','ice']){
   const result=await page.evaluate(id=>{
    renderThemePicker();document.querySelector('[data-theme-variant="'+id+'"]').click();navigate(iso(),'day');
    const css=s=>getComputedStyle(document.querySelector(s));
    if(document.querySelector("#agenda-bar button"))throw Error("Unexpected Today header control");
    const sizes=Array.from(document.querySelectorAll('.agenda-tools button,#violet-add-task'),el=>[el.offsetWidth,el.offsetHeight]);
    const surface=css('#agenda').backgroundColor,toolbar=css('.agenda-tools').backgroundColor;
    const task=css('#agenda .violet-event-card.plain').backgroundColor;
    const date=css('#agenda-bar').color;
    navigate(iso(),'calendar');
    const ordinary=css('.cal-cell:not(.outside):not(.chosen):not(.today)');
    return {sizes,surface,toolbar,task,date,border:ordinary.borderTopColor,cell:ordinary.backgroundColor};
   },id);
   if(id==='plum'){assert.equal(result.border,'rgb(214, 191, 203)');assert.notEqual(result.cell,'rgba(0, 0, 0, 0)');continue}
   if(!reference)reference=result.sizes;
   assert.deepEqual(result.sizes,reference,id);
   assert.equal(result.surface,result.toolbar,id);assert.equal(result.surface,result.task,id);
   const light=Number(result.surface.match(/\d+/)[0])>200;
   assert.equal(light,id!=='violet',id);
  }
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 208 Android status bar follows actual date header including icon contrast',async()=>{
 const {page,context,errors}=await open();
 try{
  for(const id of ['plum','silver','indigo','aurora','graphite','rhythm','ice','violet']){
   const checks=await page.evaluate(id=>{
    renderThemePicker();document.querySelector('[data-theme-variant="'+id+'"]').click();
    const check=()=>{
     if(id==='plum')return [statusColors.at(-1),{color:'#392631',dark:true}];
     const rgb=getComputedStyle($('agenda-bar')).backgroundColor.match(/\d+/g);
     const hex='#'+rgb.map(n=>Number(n).toString(16).padStart(2,'0')).join('');
     return [statusColors.at(-1),{color:hex,dark:!['graphite','rhythm'].includes(id)}];
    };
    const first=check();navigate(selected,'calendar');navigate(selected,'day');
    return [first,check()];
   },id);
   for(const [actual,expected] of checks)assert.deepEqual(actual,expected,id);
  }
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 209 calendar management, schedules, rollback and isolation',async()=>{
 const {page,context,errors}=await open();
 try{
  const tap=s=>page.tap(s),list=()=>tap('#calendar-switch');
  const submit=async name=>{await page.fill('#cal-name',name);await tap('#calendar-list [type=submit]')};
  const go=()=>page.evaluate(()=>navigate(iso(),'calendar'));
  const current=()=>page.evaluate(()=>state.calendarName||'Основной');
  await go();await page.evaluate(()=>{state.prefs.calendarDayNotes={[selected]:{text:'Дом',icons:[]}};persist()});
  await list();assert.equal(await page.locator('.cal-remove').count(),0);
  await tap('#cal-create');await submit('   ');await page.waitForSelector('#calendar-list [role=alert]');
  await submit('основной');assert.match(await page.innerText('#calendar-list [role=alert]'),/уже есть/);
  await submit('Рабочий');assert.equal(await current(),'Рабочий');
  const work=await page.evaluate(()=>state.calendarId);
  assert.equal(await page.evaluate(()=>occupied(selected)),0);
  await tap('#calendar-schedule-open');await tap('#calendar-schedule-close');
  await tap('#calendar-schedule-open');await tap('#calendar-schedule-form .calendar-save');
  assert.ok(await page.evaluate(()=>!!state.prefs.calendarSchedule));
  await page.evaluate(()=>{ensureHourlyDay()[7].text='Офис';persist()});
  await list();await tap('[data-id="'+work+'"] .cal-edit');await submit('Смены');
  assert.equal(await current(),'Смены');
  await page.reload();await go();assert.equal(await current(),'Смены');
  assert.equal(await page.evaluate(()=>slots()[7].text),'Офис');
  await list();await tap('[data-id=main] .cal-edit');await submit('Личный');
  await list();await tap('[data-id=main] .cal-select');assert.equal(await current(),'Личный');
  assert.deepEqual(await page.evaluate(()=>[state.prefs.calendarDayNotes[selected].text,!!state.prefs.calendarSchedule]),['Дом',false]);
  await list();await tap('.cal-remove');await tap('#calendar-list footer button:first-child');
  await tap('[data-id="'+work+'"] .cal-select');assert.equal(await current(),'Смены');
  await tap('#calendar-schedule-open');await tap('#calendar-schedule-remove');
  assert.equal(await page.evaluate(()=>!!state.prefs.calendarSchedule),false);
  await list();await tap('.cal-remove');
  await page.evaluate(()=>{window.realPersist=persist;persist=()=>false});
  await tap('.cal-danger');assert.equal(await current(),'Смены');
  await page.evaluate(()=>{persist=window.realPersist});await tap('.cal-danger');
  assert.equal(await current(),'Личный');
  await list();await tap('#cal-create');await submit('Временный');
  await list();await tap('[data-id=main] .cal-select');await list();await tap('.cal-remove');await tap('.cal-danger');
  await page.reload();await go();
  assert.deepEqual(await page.evaluate(()=>[state.calendarId,state.calendarName,state.otherCalendars.length,state.prefs.calendarDayNotes[selected].text]),['main','Личный',0,'Дом']);
  await page.evaluate(()=>navigate('2026-03-01','calendar'));await tap('#calendar-today');
  assert.ok(await page.evaluate(()=>selected===iso()));
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});
test('Planner 209 equal calendar buttons and long names across themes',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.setViewportSize({width:320,height:680});
  await page.evaluate(()=>{state.calendarName='Очень длинное название рабочего графика';navigate(iso(),'calendar')});
  for(const id of ['violet','ice','graphite','rhythm','plum','silver','indigo','aurora']){
   const fits=await page.evaluate(id=>{
    renderThemePicker();document.querySelector('[data-theme-variant="'+id+'"]').click();
    const rects=[...document.querySelectorAll('#calendar-top-tools button')].map(b=>b.getBoundingClientRect());
    $('calendar-switch').click();
    const d=$('calendar-list'),ok=d.scrollWidth<=d.clientWidth&&d.querySelector('.cal-option').scrollWidth<=d.querySelector('.cal-option').clientWidth;
    d.close();d.remove();
    return ok&&rects.length===3&&rects.every(r=>Math.abs(r.width-rects[0].width)<1&&r.height===44&&r.right<=320);
   },id);assert.ok(fits,id);
  }
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 210 recover only the selected empty day, deduplicate history, keep other calendars and ignore theme writes',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{
   const date=iso(),next=addDays(date,1);
   ensureHourlyDay(next)[9].text='Завтра';
   state.hourlyDays[date]=blankHourlyRows();persist();render();
   const saved=blankHourlyRows();Object.assign(saved[5],{text:'Работа',time:'09:15',endTime:'12:00'});
   const colors=Array(24).fill('none');colors[5]='green';
   const entries=[{id:'main',name:'Основной',rows:saved,colors}];
   AndroidFiles.dayHistory=(token,d,full,offset)=>setTimeout(()=>dayHistoryReady(token,JSON.stringify({results:full?[{time:Date.now(),entries},{time:Date.now(),entries}]:[],failed:0,total:1,next:1})),10);
  });
  await page.tap('#day-find');await page.tap('.history-more');
  await page.waitForSelector('#day-history details button');
  assert.equal(await page.locator('#day-history details').count(),1);
  assert.equal(await page.evaluate(()=>occupied(selected)),0);
  page.once('dialog',d=>d.dismiss());await page.tap('#day-history details button');
  assert.equal(await page.evaluate(()=>occupied(selected)),0);
  page.once('dialog',d=>d.accept());await page.tap('#day-history details button');
  assert.deepEqual(await page.evaluate(()=>[slots()[5].text,slots()[5].time,slots()[5].endTime,slots()[5].color,slots(addDays(selected,1))[9].text]),['Работа','09:15','12:00','green','Завтра']);
  assert.ok(await page.evaluate(()=>{
   const before=localStorage.getItem(KEY);renderThemePicker();
   for(const id of ['plum','silver','ice','rhythm','graphite','indigo','aurora','violet'])document.querySelector('[data-theme-variant="'+id+'"]').click();
   return before===localStorage.getItem(KEY)&&slots()[5].text==='Работа';
  }));
  await page.reload();await page.waitForSelector('#agenda');
  assert.equal(await page.evaluate(()=>slots()[5].text),'Работа');
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 211 Today opens at the current interval on launch, tap and resume',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.setViewportSize({width:360,height:720});
  const time=async t=>page.clock.setFixedTime(new Date('2027-01-08T'+t+':00+03:00'));
  const check=async expected=>{
   const info=await page.evaluate(()=>{
    const paper=$('agenda'),now=new Date(),min=now.getHours()*60+now.getMinutes();
    const row=[...paper.querySelectorAll('[data-end-minute]')].find(el=>+el.dataset.endMinute>min);
    const top=paper.getBoundingClientRect().top,bottom=document.querySelector('.tabs').getBoundingClientRect().top;
    const rect=row.getBoundingClientRect(),next=row.nextElementSibling?.getBoundingClientRect();
    return [row.querySelector('time').textContent,rect.top>=top-1,rect.bottom<=bottom, !next||next.bottom<=bottom];
   });
   assert.deepEqual(info,[expected,true,true,true]);
  };
  await time('22:00');await page.reload();await page.waitForSelector('#agenda');
  await check('22:00–23:00');
  for(const t of ['07:05','12:45','22:00','23:59','00:01']){
   await time(t);await page.evaluate(()=>navigate(addDays(iso(),1),'calendar'));
   await page.tap('.tabs [data-ice-action=today]');
   const h=Number(t.slice(0,2));await check(t.slice(0,2)+':00–'+String(h+1).padStart(2,'0')+':00');
  }
  await time('13:47');
  await page.evaluate(()=>{
   const rows=ensureHourlyDay();rows[3]={text:'Работа',time:'12:15',endTime:'15:15',color:'none'};
   navigate(iso(),'day');
  });
  await check('12:15–15:15');
  await page.evaluate(()=>{$('agenda').scrollTop=0;window.onPlannerResume()});
  await page.waitForTimeout(100);await check('12:15–15:15');
  await page.evaluate(()=>{$('agenda').scrollTop=0});
  await page.waitForTimeout(150);assert.equal(await page.evaluate(()=>$('agenda').scrollTop),0);
  await page.tap('.tabs [data-ice-action=today]');await check('12:15–15:15');
  await page.evaluate(()=>navigate(addDays(iso(),1),'day'));
  const y=await page.evaluate(()=>{const a=$('agenda');a.scrollTop=42;window.onPlannerResume();return a.scrollTop});
  await page.waitForTimeout(100);assert.equal(await page.evaluate(()=>$('agenda').scrollTop),y);
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 211 painted intervals and empty dividers reach both screen edges',async()=>{
 const {page,context,errors}=await open();
 try{
  for(const width of [320,360,393,480]){
   await page.setViewportSize({width,height:800});
   for(const id of ['violet','aurora','indigo','plum','silver','ice','graphite','rhythm']){
    const valid=await page.evaluate(id=>{
     renderThemePicker();document.querySelector('[data-theme-variant="'+id+'"]').click();
     const card=document.querySelector('[data-violet-open="6"]');
     window.agendaPaint(6,'cyan');
     return [card,card.parentElement,document.querySelector('.agenda-free')].every(el=>{
      const r=el.getBoundingClientRect();
      if(id==='plum')return r.left>0&&Math.abs(innerWidth-r.right-r.left)<1&&r.width>innerWidth*.85;
      return r.left===0&&r.right===innerWidth&&el.querySelector('time').getBoundingClientRect().left===14;
     })&&$('agenda').scrollWidth===$('agenda').clientWidth;
    },id);
    assert.ok(valid,id+' '+width);
   }
  }
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 212 neutral weekends and visible month numbers in every palette',async()=>{
 const {page,context}=await open();
 try{
  for(const id of ['ice','graphite','rhythm','violet','plum','indigo','silver','aurora']){
   const result=await page.evaluate(id=>{
    renderThemePicker();document.querySelector('[data-theme-variant="'+id+'"]').click();
    navigate('2027-03-15','calendar');
    const month=$('cal-2027-03');
    const styles=selector=>Array.from(month.querySelectorAll(selector),el=>{
     const s=getComputedStyle(el);return [s.color,s.backgroundColor,s.borderTopColor].join();
    }).slice(0,7);
    return {headers:styles('.weekday'),dates:styles('.cal-cell'),numbers:styles('.calendar-date-number'),
     marks:[...document.querySelectorAll('#calendar-stream .calendar-month')].every(m=>{
      const mark=m.querySelector('.month-watermark'),s=getComputedStyle(mark);
      if(id==='plum')return s.display==='none';
      return mark.offsetWidth>0 && +s.opacity===.09 && s.pointerEvents==='none' && +mark.textContent===+m.dataset.month.slice(-2);
     })};
   },id);
   assert.ok(result.marks,id);
   for(const week of [result.headers,result.dates,result.numbers]){
    assert.equal(week.length,7);assert.equal(new Set(week).size,1,id+' '+week);
   }
  }
 }finally{await context.close()}
});

test('Planner 213 Glass persists and keeps the planner accessible',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.evaluate(()=>{renderThemePicker();document.querySelector('[data-theme-variant=glass]').click()});
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');
  assert.equal(await page.getAttribute('body','data-color-theme'),'glass');
  for(const width of [320,393]){
   await page.setViewportSize({width,height:720});
   for(const name of ['day','calendar','notes','photos','workout']){
    await page.evaluate(name=>navigate(iso(),name),name);
    const bad=await page.evaluate(()=>[...document.querySelectorAll('#ice-add,#note-add,[data-media-new-folder],#calendar-today,#violet-add-task,[data-workout-history]')].filter(el=>el.offsetWidth&&el.getBoundingClientRect().right>innerWidth+1).map(el=>el.outerHTML.slice(0,100)));
    assert.deepEqual(bad,[],name);
   }
  }
  await page.evaluate(()=>openIceMenu());
  await page.click('[data-more-menu=calculator]');
  assert.ok(await page.isVisible('#calculator-dialog'));
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 213 Glass secondary pages, panels and return to Ice',async()=>{
 const {page,context,errors}=await open();
 try{
  await page.setViewportSize({width:320,height:710});
  await page.evaluate(()=>{renderThemePicker();document.querySelector('[data-theme-variant=glass]').click()});
  for(const [name,trigger,dialog] of [['week'],['wishes','[data-wish-add]','#wish-editor'],['savings','#savings-configure','#savings-settings'],['events','#event-add','#reminder-dialog'],['day','#copy-open','#copy-dialog'],['calendar','#calendar-switch','#calendar-list'],['workout'],['photos'],['betting']]){
   await page.evaluate(name=>navigate(iso(),name),name);
   assert.ok(await page.isVisible('#view'),name);
   if(trigger){
    await page.locator(trigger).first().click();
    assert.ok(await page.isVisible(dialog),name);
    await page.evaluate(id=>$(id.slice(1)).close(),dialog);
   }
  }
  await page.evaluate(()=>{navigate(iso(),'day');renderThemePicker();document.querySelector('[data-theme-variant=ice]').click()});
  assert.equal(await page.getAttribute('body','data-variant'),'ice');
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 214 Glass marks today independently and refreshes menu icons',async()=>{
 const {page,context}=await open();
 try{
  await page.evaluate(()=>{renderThemePicker();document.querySelector('[data-theme-variant=glass]').click();navigate(addDays(iso(),1),'calendar')});
  assert.equal(await page.locator('.tabs .glass-icon').count(),3);
  for(const width of [320,393,480]){
   await page.setViewportSize({width,height:800});
   const info=await page.evaluate(()=>{
    const cell=document.querySelector('.cal-cell.today:not(.outside)'),num=cell.querySelector('.calendar-date-number');
    const gap=cell.getBoundingClientRect().right-num.getBoundingClientRect().right;
    return [cell.classList.contains("chosen"),getComputedStyle(num).backgroundColor,getComputedStyle(num).color,gap>=0&&gap<=10];
   });
   assert.deepEqual(info,[false,'rgb(0, 0, 0)','rgb(255, 255, 255)',true]);
  }
  await page.evaluate(()=>{iceMarks().days[iso()]='green';navigate(iso(),'calendar');openIceMenu()});
  assert.equal(await page.locator('.cal-cell.today:not(.outside)').evaluate(el=>getComputedStyle(el).backgroundColor),'rgb(178, 245, 34)');
  assert.equal(await page.locator('[data-more-menu]:not(:has(.glass-icon))').count(),0);
  await page.evaluate(()=>{$('ice-menu-dialog').close();renderThemePicker();document.querySelector('[data-theme-variant=ice]').click()});
  assert.equal(await page.locator('.tabs .glass-icon').count(),0);
 }finally{await context.close()}
});

test('Planner 215 Glass dock insets and add button scale together',async()=>{
 const {page,context}=await open();
 try{
  await page.evaluate(()=>{state.prefs.mainMenu=['day','calendar','notes'];renderThemePicker();document.querySelector('[data-theme-variant=glass]').click()});
  for(const width of [320,360,393,430]){
   await page.setViewportSize({width,height:820});
   for(const name of ['day','calendar','notes']){
    const metrics=await page.evaluate(name=>{
     navigate(iso(),name);
     const rect=q=>document.querySelector(q).getBoundingClientRect();
     const nav=rect('.tabs'),active=rect('.tabs .tab.active');
     const result=[rect('.tabs .tab').left-nav.left,active.top-nav.top,nav.bottom-active.bottom,nav.height];
     if(name==='day'){
      const add=rect('#violet-add-task');
      result.push(add.width,add.height,rect('#agenda').bottom-add.bottom);
     }
     return result.map(Math.round);
    },name);
    const expected=[5,5,5,Math.min(70,Math.max(58,width*.1726))];
    if(name==='day')expected.push(Math.min(52,Math.max(41,width*.1252)),Math.min(43,Math.max(34,width*.1032)),6);
    assert.deepEqual(metrics,expected.map(Math.round),name+width);
   }
  }
  await page.evaluate(()=>navigate(iso(),'day'));
  await page.tap('#violet-add-task');
  assert.ok(await page.isVisible('#violet-editor-text'));
 }finally{await context.close()}
});

test('Planner 216 Mint persists, shares Glass date geometry and preserves custom fills',async()=>{
 const {page,context,errors}=await open();
 try{
  const choose=id=>page.evaluate(id=>{renderThemePicker();document.querySelector('[data-theme-variant="'+id+'"]').click()},id);
  const calendar=()=>page.evaluate(()=>{
   const other=addDays(iso(),1);
   iceMarks().days[other]='green';
   navigate(iso(),'calendar');
   const cell=document.querySelector('.cal-cell.today:not(.outside)'),date=cell.querySelector('.calendar-date-number');
   const c=cell.getBoundingClientRect(),d=date.getBoundingClientRect();
   return [c.width,c.height,c.right-d.right,d.top-c.top,getComputedStyle(document.querySelector('.cal-cell[data-day-color=green]')).backgroundColor];
  });
  await choose('glass');
  const original=await calendar();
  await choose('mint');
  assert.deepEqual(await calendar(),original);
  assert.equal(original[4],'rgb(178, 245, 34)');
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');
  assert.equal(await page.getAttribute('body','data-color-theme'),'mint');
  assert.equal(await page.getAttribute('body','data-dark'),'true');
  await page.evaluate(()=>navigate(iso(),'day'));
  assert.match(await page.locator('body').evaluate(el=>getComputedStyle(el).backgroundImage),/radial-gradient/);
  assert.match(await page.locator('#violet-add-task').evaluate(el=>getComputedStyle(el).backgroundImage),/linear-gradient/);
  assert.equal(await page.locator('.tabs .glass-icon').count(),3);
  await choose('glass');
  assert.equal(await page.getAttribute('body','data-dark'),'false');
  assert.deepEqual(errors,[]);
 }finally{await context.close()}
});

test('Planner 217 both Glass calendars use the original Violet day layout',async()=>{
 const {page,context}=await open();
 try{
  await page.clock.setFixedTime(new Date('2026-12-29T12:00:00+03:00'));
  for(const width of [320,360,393,480]){
   await page.setViewportSize({width,height:820});
   let reference;
   for(const id of ['violet','glass','mint']){
    const metrics=await page.evaluate(async id=>{
     renderThemePicker();document.querySelector('[data-theme-variant="'+id+'"]').click();
     state.prefs.calendarDayNotes={'2026-12-23':{text:'3000'}};
     navigate(iso(),'calendar');await document.fonts.ready;
     const month=$('cal-2026-12'),origin=month.getBoundingClientRect();
     return [...month.querySelectorAll('.cal-grid,.weekday,.cal-cell,.calendar-date-number,.cal-count,.calendar-day-text')].map(el=>{
      const s=getComputedStyle(el),b=el.getBoundingClientRect();
      return [b.x-origin.x,b.y-origin.y,b.width,b.height,s.gap,s.padding,s.fontSize,s.fontWeight,s.lineHeight,s.borderWidth,s.borderRadius,s.outlineStyle,s.outlineWidth];
     });
    },id);
    if(!reference)reference=metrics;else assert.deepEqual(metrics,reference,id+' '+width);
   }
  }
 }finally{await context.close()}
});

test('Planner 218 Mint uses its own Android chrome on launch and tab switches',async()=>{
 const {page,context}=await open();
 try{
  await page.evaluate(()=>{renderThemePicker();document.querySelector('[data-theme-variant=mint]').click()});
  await page.reload();await page.waitForFunction(()=>document.documentElement.dataset.appReady==='true');
  for(const name of ['day','calendar','notes','photos','workout','events','week','savings','wishes','day']){
   const status=await page.evaluate(name=>{navigate(iso(),name);return statusColors.at(-1)},name);
   assert.deepEqual(status,{color:'#101418',dark:true},name);
  }
  await page.evaluate(()=>{renderThemePicker();document.querySelector('[data-theme-variant=violet]').click()});
  assert.equal(await page.evaluate(()=>statusColors.at(-1).color),'#000000');
 }finally{await context.close()}
});

test('Planner 219 Plum shares Glass menu and preserves custom color under today badge',async()=>{
 const {page,context}=await open();
 try{
  const menus=[];
  for(const id of ['glass','plum']){
   menus.push(await page.evaluate(id=>{
    renderThemePicker();document.querySelector('[data-theme-variant='+id+']').click();navigate(iso(),'calendar');openIceMenu();
    const rows=[...document.querySelectorAll('[data-more-menu]')].map(e=>[e.dataset.moreMenu,e.offsetHeight,!!e.querySelector('.glass-icon')]);
    $('ice-menu-dialog').close();return rows;
   },id));
  }
  assert.ok(menus[0].length>0);
  assert.deepEqual(menus[1],menus[0]);
  const badge=await page.locator('.cal-cell.today:not(.outside) .calendar-date-number').evaluate(el=>{
   const s=getComputedStyle(el);return [s.backgroundColor,s.color,s.borderRadius];
  });
  assert.deepEqual(badge,['rgb(255, 255, 255)','rgb(217, 31, 54)','50%']);
  await page.evaluate(()=>{iceMarks().days[iso()]='green';navigate(iso(),'calendar')});
  assert.equal(await page.locator('.cal-cell.today:not(.outside)').evaluate(el=>getComputedStyle(el).backgroundColor),'rgb(178, 245, 34)');
 }finally{await context.close()}
});

test('Planner 220 Plum day keeps Glass layout and a transparent week',async()=>{
 const {page,context}=await open();
 try{
  const layouts=[];
  for(const id of ['glass','plum']){
   layouts.push(await page.evaluate(id=>{
    renderThemePicker();document.querySelector('[data-theme-variant='+id+']').click();navigate(iso(),'day');
    return ['#agenda-bar','.home-date-strip','.home-date-strip button[aria-current=date]','.agenda-tools','#copy-open','#clear-day-open','#agenda','#violet-add-task','.tabs'].map(selector=>{
     const node=document.querySelector(selector),r=node.getBoundingClientRect();
     return [r.left,r.top,r.width,r.height];
    });
   },id));
  }
  assert.deepEqual(layouts[1],layouts[0]);
  assert.equal(await page.locator('.home-date-strip').evaluate(el=>getComputedStyle(el).backgroundColor),'rgba(0, 0, 0, 0)');
 }finally{await context.close()}
});

test('Planner 222 calendar and notes start with controls across palettes',async()=>{
 const {page,context}=await open();
 try{
  for(const id of ['violet','ice','graphite','rhythm','aurora','indigo','silver','glass','mint','plum']){
   await page.evaluate(id=>{renderThemePicker();document.querySelector('[data-theme-variant='+id+']').click()},id);
   for(const [section,selector] of [['calendar','#calendar-top-tools'],['notes','#view>.notes-tools']]){
    await page.evaluate(section=>navigate(iso(),section),section);
    const compact=await page.locator(selector).evaluate(el=>{
     const first=el.querySelector('button,input');
     return ['none','normal','""'].includes(getComputedStyle(el,'::before').content)&&first.getBoundingClientRect().top-el.getBoundingClientRect().top<30;
    });
    assert.ok(compact,id+' '+section);
   }
  }
 }finally{await context.close()}
});
