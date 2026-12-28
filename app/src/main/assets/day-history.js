(()=>{
'use strict';
let receive=null;
window.dayHistoryReady=(token,data)=>receive?.(token,data);
function readDay(source,date){
 const rows=source.hourlyDays?.[date];
 return {id:source.calendarId||source.id||'main',name:source.calendarName||source.name||'Основной',
  rows:rows?.some(r=>r.text.trim())?rows:source.days?.[date],colors:source.iceMarks?.slots?.[date]};
}
function normalized(item,date){
 if(![9,18,24].includes(item.rows?.length))return;
 const rows=blankHourlyRows(),colors=Array(24).fill('none');
 const index=(i,length)=>length===9?6+i*2:length===18?6+i:i;
 item.rows.forEach((r,i)=>{
  const at=index(i,item.rows.length);
  if(!r.text?.trim())return;
  rows[at]={text:r.text,color:'none',time:r.time||TIMES[i]?.split('–')[0]};
  if(r.endTime)rows[at].endTime=r.endTime;
 });
 item.colors?.forEach((key,i)=>{if(Object.hasOwn(ICE_COLORS,key))colors[index(i,item.colors.length)]=key});
 if(!validHourlyDays({[date]:rows}))return;
 const shown=rows.filter(r=>r.text.trim()).sort((a,b)=>a.time.localeCompare(b.time));
 if(shown.length)return {rows,colors,shown};
}
function search(){
 if($('day-history'))return;
 const date=selected,active=state.calendarId||'main',name=state.calendarName||'Основной';
 const dialog=document.createElement('dialog');dialog.id='day-history';
 dialog.innerHTML='<header><strong>Вернуть расписание</strong><button aria-label="Закрыть">×</button></header><p></p><div class="history-list"></div><p role="status"></p><button class="history-more">Проверить полные копии</button>';
 document.body.append(dialog);
 dialog.querySelector('p').textContent=fmt(date,{day:'numeric',month:'long',year:'numeric'})+' · '+name;
 const list=dialog.querySelector('.history-list'),status=dialog.querySelector('[role=status]'),more=dialog.querySelector('.history-more');
 more.hidden=true;
 dialog.querySelector('header button').onclick=()=>dialog.close();
 dialog.onclose=()=>{receive=null;dialog.remove()};
 dialog.showModal();
 const seen=new Set(),session=Date.now().toString(36);
 let failures=0,stopped=false;
 function add(item,label){
  const found=normalized(item,date);
  if(!found)return;
  const {rows,colors,shown}=found;
  const key=JSON.stringify([item.id,rows,colors]);
  if(seen.has(key))return;
  seen.add(key);
  const card=document.createElement('details'),summary=document.createElement('summary');
  summary.textContent=item.name+' · '+shown.length+' зан. · '+label;
  card.append(summary);card.open=seen.size===1;
  for(const row of shown){
   const line=document.createElement('div');
   line.textContent=row.time+'–'+violetTaskEnd(row)+'  '+row.text;
   card.append(line);
  }
  const action=document.createElement('button');
  action.textContent='Вернуть в «'+name+'»';
  action.onclick=()=>{
   if(date!==selected||active!==(state.calendarId||'main')||occupied(date)||state.reminders.some(r=>r.date===date&&r.slot>=0)){
    alert('Расписание изменилось или содержит напоминания. Ничего не перезаписано.');return;
   }
   if(!confirm('Вернуть '+shown.length+' занятий за '+fmt(date)+' в «'+name+'»? Остальные дни и календари сохранятся. Напоминания не добавятся.'))return;
   const before=state,marks=state.iceMarks||{version:1,days:{},slots:{}};
   state={...state,hourlyDays:{...state.hourlyDays,[date]:rows},iceMarks:{...marks,slots:{...marks.slots,[date]:colors}}};
   if(!persist()){state=before;alert($('save-state').textContent);return}
   stopped=true;dialog.close();render();toast('Расписание восстановлено');
  };
  card.append(action);list.append(card);
 }
 for(const source of [state,...(state.otherCalendars||[])])add(readDay(source,date),'на телефоне');
 function done(full){
  status.textContent=(seen.size?'Найдено вариантов: '+seen.size:'За эту дату записей не найдено.')+(failures?' Не прочитано копий: '+failures+'.':'');
  more.hidden=full||!window.AndroidFiles?.dayHistory;
 }
 function load(full,offset){
  if(!dialog.open||stopped)return;
  if(!window.AndroidFiles?.dayHistory){done(true);return}
  more.hidden=true;
  const token=session+'-'+full+'-'+offset;
  status.textContent=(full?'Проверяю полные копии… ':'Проверяю историю… ')+offset;
  receive=(id,data)=>{
   if(token!==id||!dialog.open||stopped)return;
   try{
    const batch=JSON.parse(data);
    failures+=batch.failed||0;
    for(const entry of batch.results){
     const label=new Date(entry.time).toLocaleString('ru-RU',{day:'numeric',month:'short',hour:'2-digit',minute:'2-digit'});
     for(const item of entry.entries)add(item,label);
    }
    if(batch.next<batch.total&&batch.next>offset){setTimeout(()=>load(full,batch.next),20);return}
   }catch{failures++}
   done(full);
  };
  AndroidFiles.dayHistory(token,date,full,offset);
 }
 more.onclick=()=>load(true,0);
 load(false,0);
}
window.mountDayHistory=(tools,empty)=>{
 const label=document.createElement('button');label.id='day-source';
 label.textContent=(state.calendarName||'Основной')+' ▾';
 label.onclick=showCalendars;
 $('agenda-bar').append(label);
 if(empty){
  const find=document.createElement('button');find.id='day-find';find.textContent='Найти расписание за этот день';
  find.onclick=search;tools.after(find);
 }
};
})();
