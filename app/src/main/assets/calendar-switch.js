'use strict';
// Keep the selected calendar in the original fields so existing editors and backups still work.
const calendarFields=['days','hourlyDays','iceMarks','dayColors','reminders'];
const calendarPrefs=['calendarDayNotes','calendarSchedule'];
function allCalendarReminders(s){
 return [...(s.reminders||[]),...(s.otherCalendars||[]).flatMap(c=>c.reminders||[])];
}
function validCalendars(s){
 if(s.otherCalendars===undefined)return !s.calendarId;
 const list=s.otherCalendars;
 if(!Array.isArray(list)||!list.every(c=>c&&typeof c==='object'))return false;
 const ids=[s.calendarId,...list.map(c=>c.id)];
 return ids.includes('main')&&new Set(ids).size===ids.length&&ids.every(id=>typeof id==='string'&&/^[a-z0-9_-]+$/i.test(id))&&
 [s.calendarName,...list.map(c=>c.name)].every(n=>typeof n==='string'&&n.trim()&&n.length<=40)&&
 list.every(c=>validState({version:1,...Object.fromEntries(calendarFields.map(k=>[k,c[k]]))}))&&validReminders(allCalendarReminders(s));
}
function selectCalendar(next,removeCurrent=false){
 const old=state, current={id:old.calendarId||'main',name:old.calendarName||'Основной'};
 const updated={...old,prefs:{...old.prefs},calendarId:next.id,calendarName:next.name,
  otherCalendars:[...(old.otherCalendars||[]).filter(c=>c.id!==next.id),...(removeCurrent?[]:[current])]};
 for(const key of calendarFields){current[key]=old[key];updated[key]=next[key]}
 for(const key of calendarPrefs){current[key]=old.prefs[key];updated.prefs[key]=next[key]}
 state=updated;
 if(!persist()){state=old;return false}
 calendarTap=null;
 return true;
}
function activateReminderCalendar(id){
 const target=state.otherCalendars?.find(c=>c.reminders?.some(r=>r.id===id));
 return !target||selectCalendar(target);
}
function mountCalendarSwitch(bar){
 let button=$('calendar-switch');
 if(!button){
  button=document.createElement('button');button.id='calendar-switch';button.type='button';
  button.onclick=showCalendars;bar.prepend(button);
 }
 const name=state.calendarName||'Основной';
 button.innerHTML='<span>'+esc(name)+'</span>'+calendarGlyph('down');
 button.setAttribute('aria-label','Календари · '+name+' · управление');
 button.setAttribute('aria-haspopup','dialog');
}
function calendarGlyph(key){
 const paths={
  down:'M6 9l6 6 6-6',close:'M6 6l12 12M6 18L18 6',plus:'M12 5v14M5 12h14',
  edit:'M4 16L16 4q2-2 4 0t0 4L8 20l-5 1zM14 6l4 4',
  remove:'M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15M10 10v7m4-7v7',
  check:'M5 12l5 5L20 7'
 };
 return '<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="'+paths[key]+'"/></svg>';
}
function showCalendars(){
 if($('calendar-list'))return;
 $('calendar-preview')?.close();
 const dialog=document.createElement('dialog');
 dialog.id='calendar-list';
 dialog.setAttribute('aria-labelledby','cal-manager-title');
 dialog.innerHTML='<header><h2 id="cal-manager-title" tabindex="-1">Календари</h2><button aria-label="Закрыть">'+calendarGlyph('close')+'</button></header><section></section><p role="alert" hidden></p>';
 document.body.append(dialog);
 const panel=dialog.querySelector('section'),title=dialog.querySelector('h2'),error=dialog.querySelector('[role=alert]');
 const active=state.calendarId||'main';
 const calendars=[{id:active,name:state.calendarName||'Основной'},...(state.otherCalendars||[])]
  .sort((a,b)=>a.id==='main'?-1:b.id==='main'?1:a.name.localeCompare(b.name,'ru'));
 function reset(text){
  title.textContent=text;panel.replaceChildren();error.hidden=true;
 }
 function fail(message){error.textContent=message;error.hidden=false}
 function finish(){
  const top=$('view').scrollTop;
  calendarTap=null;dialog.close();dialog.remove();render();
  requestAnimationFrame(()=>{if(tab==='calendar')$('view').scrollTop=top});
 }
 function save(next){
  const before=state;
  state=next;
  if(!persist()){state=before;fail($('save-state').textContent);return}
  finish();
 }
 function choose(c,discard=false){
  if(c.id===active){dialog.close();return}
  if(!selectCalendar(c,discard)){fail($('save-state').textContent);return}
  finish();
 }
 function list(){
  reset('Календари');
  panel.innerHTML='<div class="cal-options"></div><button class="cal-primary" id="cal-create">'+calendarGlyph('plus')+'Добавить календарь</button>';
  for(const c of calendars){
   const row=document.createElement('div');row.className='cal-option';row.dataset.id=c.id;
   const name=esc(c.name);
   row.innerHTML='<button class="cal-select" aria-pressed="'+(c.id===active)+'"><i>'+(c.id===active?calendarGlyph('check'):'')+'</i><span>'+name+'</span></button>'+
    '<button class="cal-edit" aria-label="Переименовать">'+calendarGlyph('edit')+'</button>'+
    (c.id==='main'?'<span></span>':'<button class="cal-remove" aria-label="Удалить">'+calendarGlyph('remove')+'</button>');
   row.querySelector('.cal-select').onclick=()=>choose(c);
   for(const action of row.querySelectorAll('[aria-label]'))action.setAttribute('aria-label',action.getAttribute('aria-label')+' · '+c.name);
   row.querySelector('.cal-edit').onclick=()=>edit(c);
   if(c.id!=='main')row.querySelector('.cal-remove').onclick=()=>remove(c);
   panel.firstElementChild.append(row);
  }
  $('cal-create').onclick=()=>edit(null);
  if(dialog.open)title.focus();
 }
 function edit(c){
  reset(c?'Переименовать':'Новый календарь');
  panel.innerHTML='<form><label for="cal-name">Название</label><input id="cal-name" maxlength="40" autocomplete="off" placeholder="Например, Рабочий"><footer><button type="button">Отмена</button><button type="submit" class="cal-primary">'+(c?'Сохранить':'Создать')+'</button></footer></form>';
  const input=$('cal-name');
  input.value=c?.name||'';input.focus();input.select();
  input.oninput=()=>{error.hidden=true};
  panel.querySelector('button').onclick=list;
  panel.querySelector('form').onsubmit=e=>{
   e.preventDefault();
   const name=input.value.trim();
   if(!name)return fail('Введи название календаря');
   if(calendars.some(item=>item.id!==c?.id&&item.name.toLowerCase()===name.toLowerCase()))return fail('Такой календарь уже есть');
   if(!c)return choose({name,id:'cal_'+Date.now().toString(36),days:{},hourlyDays:{},iceMarks:{version:1,days:{},slots:{}},dayColors:{},reminders:[]});
   if(c.id===active)save({...state,calendarName:name});
   else save({...state,otherCalendars:state.otherCalendars.map(item=>item.id===c.id?{...item,name}:item)});
  };
 }
 function remove(c){
  if(c.id==='main')return;
  reset('Удалить календарь?');
  panel.innerHTML='<p>Календарь <b>«'+esc(c.name)+'»</b>, его расписание, график, записи и напоминания будут удалены. Фото и другие календари сохранятся.</p><footer><button>Отмена</button><button class="cal-danger">Удалить</button></footer>';
  panel.querySelector('button').onclick=list;
  panel.querySelector('button').focus();
  panel.querySelector('.cal-danger').onclick=()=>{
   if(c.id===active)choose(state.otherCalendars.find(item=>item.id==='main'),true);
   else save({...state,otherCalendars:state.otherCalendars.filter(item=>item.id!==c.id)});
  };
 }
 dialog.onclose=()=>dialog.remove();
 dialog.querySelector('header button').onclick=()=>dialog.close();
 list();dialog.showModal();title.focus();
}
