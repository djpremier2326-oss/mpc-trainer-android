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
  toast('Не удалось сохранить шаблон');
 }
}
const clock=m=>String(Math.floor(m/60)%24).padStart(2,'0')+':'+String(m%60).padStart(2,'0');
const oldOpen=violetOpenEditor;
violetOpenEditor=function(index=null,hour){
 oldOpen(index,hour??0);
 const input=$('violet-editor-text'),preview=document.createElement('span');
 preview.id='agenda-symbol';
 $('violet-editor-title').append(preview);
 input.oninput=()=>{preview.textContent=icon(input.value)};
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
const original=renderVioletTimelineDay;
renderVioletTimelineDay=function(){
 if(!window.__plannerLoadFailed&&!window.__vaultRestoring&&selected>=iso()&&state.prefs.autoRoutine!==false&&!state.hourlyDays?.[selected]&&!state.days[selected]&&!hasData(selected)&&!dayEvents(selected).length)fill();
 original();
 const home=document.querySelector('.violet-event-home'),paper=home.querySelector('.violet-event-paper');
 const tools=home.querySelector('.ice-day-tools');
 tools.firstElementChild.setAttribute("aria-label","Цвет дня");
 const bar=document.createElement('div');bar.id='agenda-bar';
 bar.append(home.querySelector('.ice-date-line span'),tools);
 home.querySelector('.ice-hero').replaceWith(bar);
 tools.className='agenda-tools';
 const week=getComputedStyle(home.querySelector('.ice-week'));
 bar.style.background=week.backgroundColor;bar.style.color=week.color;
 const wraps=[...paper.querySelectorAll('.violet-event-wrap')],rows=slots();
 const caption=document.createElement('div');caption.className='agenda-caption';
 caption.innerHTML='<span>Время</span><span>Занятие</span><button id="agenda-template">Шаблон</button>';
 paper.id='agenda';paper.replaceChildren(caption,...wraps);
 for(const wrap of wraps){
  const r=rows[wrap.dataset.violetWrap],card=wrap.querySelector('.violet-event-card');
  if(!r.color||r.color==='none')card.classList.add('plain');
  const label=document.createElement('span');label.className='agenda-label';
  label.textContent=([icon(r.text),r.text].filter(Boolean)).join(' ');
  const range=document.createElement('time');range.textContent=r.time+'–'+violetTaskEnd(r);
  const mark=card.querySelector('.violet-reminder-mark');
  card.replaceChildren(range,label);if(mark)card.append(mark);
 }
 const hours=document.createElement('details');hours.id='agenda-hours';hours.open=!wraps.length;
 hours.innerHTML='<summary>＋ Выбрать час</summary><div>'+Array.from({length:24},(_,h)=>'<button data-hour="'+h+'">'+clock(h*60)+'</button>').join('')+'</div>';
 hours.onclick=e=>{if(e.target.dataset.hour!==undefined)violetOpenEditor(null,Number(e.target.dataset.hour))};
 paper.append(hours);
 $('violet-editor-error').insertAdjacentHTML('beforebegin','<div id="agenda-duration">'+[15,30,45,60,90].map(m=>'<button data-min="'+m+'">'+m+' мин</button>').join('')+'</div>');
 const dialog=document.createElement('dialog');dialog.id='agenda-dialog';
 dialog.innerHTML='<form method="dialog"><h3>Распорядок дня</h3><label><input type="checkbox"> Автоматически заполнять новые дни</label><p>Шаблон применяется при открытии сегодняшнего или будущего дня без записей. Очищенные дни остаются пустыми.</p><button value="apply">Заполнить этот день</button><button>Закрыть</button></form>';
 home.append(dialog);
 const toggle=dialog.querySelector('input');toggle.checked=state.prefs.autoRoutine!==false;
 toggle.onchange=()=>{state.prefs.autoRoutine=toggle.checked;if(!persist())toggle.checked=state.prefs.autoRoutine=!toggle.checked};
 dialog.querySelector('[value=apply]').disabled=!!wraps.length||state.reminders.some(r=>r.date===selected&&r.slot>=0);
 dialog.onclose=()=>{if(dialog.returnValue==='apply'&&!occupied(selected)){fill();render()}};
 $('agenda-template').onclick=()=>{dialog.returnValue='';dialog.showModal()};
};
})();
