(()=>{
const routine=[
 ['07:00','07:15','Подъём, вода, умывание'],['07:15','07:45','Утренняя прогулка'],
 ['07:45','08:15','Завтрак'],['08:15','08:30','Планирование дня'],
 ['08:30','11:30','Работа'],['11:30','12:15','Обед, отдых'],['12:15','15:15','Работа'],
 ['15:15','15:30','Перерыв'],['15:30','16:30','Тренировка или личные дела'],
 ['16:30','17:00','Душ, перекус'],['17:00','19:00','Работа'],['19:00','19:40','Ужин'],
 ['19:40','20:10','Вечерняя прогулка'],['20:10','22:00','Свободное время'],
 ['22:35','22:45','Итоги и цели на завтра'],['22:45','23:00','Подготовка ко сну']
];
const symbols=[
 [/работ|офис|смена/,'💰'],[/трениров|спортзал|отжим|подтяг|разминк/,'💪'],
 [/подъ[её]м|просну|будильник/,'⏰'],[/прогул|гулять/,'🚶'],[/завтрак/,'🍳'],
 [/обед|ужин|перекус|поесть/,'🍽️'],[/душ/,'🚿'],[/планирован|итоги|цели/,'📝'],
 [/перерыв|кофе/,'☕'],[/отдых|свободное время/,'🌿'],[/ко сну|спать|отбой|сон$/,'🌙'],
 [/музык|битмейк|студи|пианино/,'🎵'],[/баскет/,'🏀'],[/бег/,'🏃'],[/чтени|читать|уч[её]б/,'📚'],
 [/футбол/,'⚽'],[/велосипед|велопрогул/,'🚴'],[/бассейн|плавани/,'🏊'],[/йог[ау]/,'🧘'],
 [/кино|фильм|сериал/,'🎬'],[/игры|поиграть/,'🎮'],[/уборк|убраться/,'🧹'],[/готовить|готовка еды/,'🍳'],
 [/врач|больниц|поликлиник/,'🩺'],[/лекарств|таблетк/,'💊'],[/оплат|плат[её]ж/,'💳'],[/стрижк|парикмахер/,'✂️'],
 [/день рождения|праздник/,'🎂'],[/самол[её]т|перел[её]т/,'✈️'],[/фото|съ[её]мк/,'📷'],
 [/магазин|покупк/,'🛒'],[/встреч/,'🤝'],[/звон|позвон/,'📞'],[/дорог|поездк/,'🚗']
];
const icon=t=>/\p{Extended_Pictographic}/u.test(t)?'':symbols.find(([re])=>re.test(t.toLowerCase()))?.[1]||'';
function fill(){
 const rows=blankHourlyRows();
 routine.forEach(([time,endTime,text],i)=>Object.assign(rows[i],{time,endTime,text}));
 state.hourlyDays??={};
 const before=state.hourlyDays[selected];
 state.hourlyDays[selected]=rows;
 if(!persist()){
  if(before)state.hourlyDays[selected]=before;else delete state.hourlyDays[selected];
  toast('Не удалось сохранить распорядок');
 }
}
const clock=m=>String(Math.floor(m/60)%24).padStart(2,'0')+':'+String(m%60).padStart(2,'0');
const oldOpen=violetOpenEditor;
violetOpenEditor=function(index=null,hour){
 oldOpen(index,hour??0);
 const input=$('violet-editor-text'),preview=document.createElement('span');
 preview.id='agenda-symbol';
 $('violet-editor-title').append(preview);
 input.oninput=()=>{const next=icon(input.value);if(preview.textContent!==next)preview.textContent=next};
 input.oninput();
 const start=$('violet-editor-start'),end=$('violet-editor-end');
 let duration=60;
 function update(){
  if(start.value)end.value=clock(Math.min(1440,violetClockMinutes(start.value)+duration));
 }
 if(index===null&&hour===undefined){
  const times=slots().filter(r=>r.text.trim()).sort((a,b)=>a.time.localeCompare(b.time));
  let minute=times.length?violetClockMinutes(violetTaskEnd(times[times.length-1])):420;
  if(minute===1440){
   minute=0;
   for(const r of times){if(violetClockMinutes(r.time)>minute)break;minute=violetClockMinutes(violetTaskEnd(r))}
  }
  start.value=clock(minute);update();
 }
 start.oninput=index===null?update:null;
 $('agenda-duration').onclick=e=>{
  if(e.target.dataset.min){duration=Number(e.target.dataset.min);update()}
 };
};
const labelFor=text=>[icon(text),text].filter(Boolean).join(' ');
// A slow save can leave taps queued over the toolbar behind a closed dialog.
let protectUntil=0;
function protectActions(){protectUntil=performance.now()+800}
for(const id of ['color-dialog','day-color-dialog','settings']){
 $(id).addEventListener('close',protectActions);
}
function protectDestructiveTap(event){
 if(!event.target.closest('#clear-day-open,#clear-day,[data-violet-delete]'))return;
 const open=document.querySelector('#agenda .violet-event-wrap.revealed');
 if(performance.now()<protectUntil||event.timeStamp<protectUntil||
    (open&&event.target.closest('#clear-day-open'))){
  event.preventDefault();event.stopImmediatePropagation();
  if(open)violetCloseSwipes();
 }
}
document.addEventListener('pointerdown',protectDestructiveTap,true);
document.addEventListener('click',protectDestructiveTap,true);
window.agendaPaint=(index,key)=>{
 protectActions();
 const wrap=document.querySelector('#agenda [data-violet-wrap="'+index+'"]');
 if(!wrap)return false;
 const card=wrap.querySelector('.violet-event-card');
 wrap.style.cssText=iceRowStyle(key);
 card.classList.toggle('plain',key==='none');
 card.classList.toggle('is-black',key==='black');
 wrap.querySelector('.violet-action-dot').style.background=iceColor(key)[1];
 violetCloseSwipes();
 return true;
};
window.agendaSaved=(index,row,sameTime)=>{
 const label=document.querySelector('[data-violet-open="'+index+'"] .agenda-label');
 if(sameTime&&label){label.textContent=labelFor(row.text);return}
 const top=$('agenda')?.scrollTop;
 render();
 const paper=$('agenda'),item=paper?.querySelector('[data-violet-wrap="'+index+'"]');
 if(!item)return;
 if(top!=null)paper.scrollTop=top;
 const box=item.getBoundingClientRect(),area=paper.getBoundingClientRect();
 const upper=area.top,lower=area.bottom-95;
 if(box.top<upper||box.bottom>lower)paper.scrollTop+=box.top-upper-40;
};
// Use local wall time, including the last interval ending at 24:00.
// No persisted state or list rebuild is needed as time advances.
let boundaryTimer;
function refreshElapsed(){
 clearTimeout(boundaryTimer);
 const paper=$('agenda');
 if(!paper||document.hidden)return;
 const now=new Date(),date=iso(now),minute=now.getHours()*60+now.getMinutes();
 let next=1440;
 for(const row of paper.querySelectorAll('[data-end-minute]')){
  const end=Number(row.dataset.endMinute);
  row.classList.toggle('elapsed',selected<date||(selected===date&&end<=minute));
  const start=Number(row.dataset.startMinute);
  row.classList.toggle('in-progress',selected===date&&start<=minute&&minute<end);
  if(selected===date&&start>minute)next=Math.min(next,start);
  if(selected===date&&end>minute)next=Math.min(next,end);
 }
 const wait=(next-minute)*60000-now.getSeconds()*1000-now.getMilliseconds();
 boundaryTimer=setTimeout(refreshElapsed,Math.min(60000,wait+30));
}
document.addEventListener('visibilitychange',refreshElapsed);
window.addEventListener('pageshow',refreshElapsed);
window.addEventListener('focus',refreshElapsed);
function addOpenTimes(paper,wraps,rows){
 let minute=0;
 function gap(limit,before){
  while(minute<limit){
   const start=minute,end=Math.min(limit,60*(1+Math.floor(start/60)));
   const button=document.createElement('button');
   button.className='agenda-free';button.dataset.startMinute=start;button.dataset.endMinute=end;
   if(start%60===0)button.dataset.hour=start/60;
   const time=document.createElement('time');
   time.textContent=clock(start)+'–'+(end===1440?'24:00':clock(end));
   button.setAttribute('aria-label','Добавить занятие '+time.textContent);
   button.append(time);
   button.onclick=()=>{
    violetCloseSwipes();violetOpenEditor(null,Math.floor(start/60));
    $('violet-editor-start').value=clock(start);$('violet-editor-end').value=clock(end);
   };
   paper.insertBefore(button,before);
   minute=end;
  }
 }
 for(const wrap of wraps){
  const row=rows[wrap.dataset.violetWrap];
  gap(violetClockMinutes(row.time),wrap);
  wrap.dataset.startMinute=violetClockMinutes(row.time);
  wrap.dataset.endMinute=violetClockMinutes(violetTaskEnd(row));
  minute=Math.max(minute,Number(wrap.dataset.endMinute));
 }
 gap(1440,null);
 refreshElapsed();
 const anchor=wraps[0]||paper.querySelector('[data-hour="7"]');
 paper.dataset.today=String(selected===iso());
 const align=()=>{
  if(paper.dataset.today==='true')scrollScheduleToNow();
  else paper.scrollTop=anchor.offsetTop;
 };
 align();
 if(!paper.scrollTop)requestAnimationFrame(()=>{if(paper.isConnected&&!paper.scrollTop)align()});
 if(document.readyState!=='complete')window.addEventListener('load',()=>{if(paper.isConnected)align()},{once:true});
}
const original=renderVioletTimelineDay;
renderVioletTimelineDay=function(){
 if(!window.__plannerLoadFailed&&!window.__vaultRestoring&&selected===iso()&&!state.prefs.agendaExampleSeen){
  state.prefs.agendaExampleSeen=true;
  if(state.prefs.autoRoutine!==false&&!state.hourlyDays?.[selected]&&!state.days[selected]&&!hasData(selected)&&!dayEvents(selected).length)fill();
  else if(!persist())delete state.prefs.agendaExampleSeen;
 }
 original();
 const home=document.querySelector('.violet-event-home'),paper=home.querySelector('.violet-event-paper');
 const tools=home.querySelector('.ice-day-tools');
 tools.firstElementChild.setAttribute("aria-label","Цвет дня");
 const bar=document.createElement('div');bar.id='agenda-bar';
 bar.append(home.querySelector('.ice-date-line span'));
 paper.before(tools);
 tools.querySelector('#copy-open').append('Копировать');
 tools.querySelector('#clear-day-open').append('Очистить');
 home.querySelector('.ice-hero').replaceWith(bar);
 tools.className='agenda-tools';$('violet-add-task').className='violet-add-task';
 home.querySelector('.ice-week').classList.add('home-date-strip');
 const week=getComputedStyle(home.querySelector('.ice-week'));
 bar.style.background=week.backgroundColor;bar.style.color=week.color;
 const wraps=[...paper.querySelectorAll('.violet-event-wrap')],rows=slots();
 paper.id='agenda';paper.replaceChildren(...wraps);
 window.mountDayHistory(tools,!wraps.length);
 for(const wrap of wraps){
  const r=rows[wrap.dataset.violetWrap],card=wrap.querySelector('.violet-event-card');
  if(!r.color||r.color==='none')card.classList.add('plain');
  const label=document.createElement('span');label.className='agenda-label';
  label.textContent=labelFor(r.text);
  const range=document.createElement('time');range.textContent=r.time+'–'+violetTaskEnd(r);
  const mark=card.querySelector('.violet-reminder-mark');
  card.replaceChildren(range,label);if(mark)card.append(mark);
 }
 addOpenTimes(paper,wraps,rows);
 $('violet-editor-error').insertAdjacentHTML('beforebegin','<div id="agenda-duration">'+[15,30,45,60,90].map(m=>'<button data-min="'+m+'">'+m+' мин</button>').join('')+'</div>');
};
})();
