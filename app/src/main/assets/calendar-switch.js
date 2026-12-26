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
function selectCalendar(next){
 const old=state, current={id:old.calendarId||'main',name:old.calendarName||'Основной'};
 const updated={...old,prefs:{...old.prefs},calendarId:next.id,calendarName:next.name,
  otherCalendars:[...(old.otherCalendars||[]).filter(c=>c.id!==next.id),current]};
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
 button.innerHTML='<span>'+esc(name)+'</span> ＋';
 button.setAttribute('aria-label','Календари · '+name+' · переключить или добавить');
}
function showCalendars(){
 $('calendar-preview')?.close();
 const dialog=document.createElement('dialog');
 dialog.id='calendar-list';
 dialog.innerHTML='<div class="dialog-head"><h2>Календари</h2><button aria-label="Закрыть">×</button></div><div class="choices"></div><form><label>Новый календарь<input required maxlength="40" placeholder="Например, Рабочий"></label><button class="btn primary">＋ Создать</button></form>';
 document.body.append(dialog);
 dialog.onclose=()=>dialog.remove();
 dialog.querySelector('button').onclick=()=>dialog.close();
 const calendars=[{name:state.calendarName||'Основной',id:state.calendarId||'main'},...(state.otherCalendars||[])];
 function choose(c){
  if(c.id!==calendars[0].id){
   if(!selectCalendar(c))return;
   const top=$('view').scrollTop;
   render();
   requestAnimationFrame(()=>{$('view').scrollTop=top});
  }
  dialog.close();
 }
 for(const c of [...calendars].sort((a,b)=>a.id==='main'?-1:b.id==='main'?1:a.name.localeCompare(b.name,'ru'))){
  const b=document.createElement('button');b.className='btn';b.textContent=(c===calendars[0]?'✓ ':'')+c.name;
  b.onclick=()=>choose(c);dialog.querySelector('.choices').append(b);
 }
 const input=dialog.querySelector('input');
 input.oninput=()=>input.setCustomValidity('');
 dialog.querySelector('form').onsubmit=e=>{
  e.preventDefault();const name=input.value.trim();
  if(!name||calendars.some(c=>c.name.toLowerCase()===name.toLowerCase())){
   input.setCustomValidity(name?'Такой календарь уже есть':'Введи название');input.reportValidity();return;
  }
  choose({name,id:'cal_'+Date.now().toString(36),days:{},hourlyDays:{},iceMarks:{version:1,days:{},slots:{}},dayColors:{},reminders:[]});
 };
 dialog.showModal();
}
