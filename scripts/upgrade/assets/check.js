if(state.notes[0]?.text!=='Запись до обновления'||slots('2026-10-11')[13].text!=='Проверка')throw Error('Text missing');
if(state.prefs.calendarDayNotes['2026-10-11'].text!=='Работа'||state.workout.exercises.pull.stage!==2)throw Error('Progress missing');
if(!state.mediaFolders[0].hidden||await (await mediaQuery('probe'))[0].blob.text()!=='original')throw Error('Album missing');
if(await (await wishPhoto('get','check-video')).text()!=='original video bytes')throw Error('Favorite missing');
const canvas=document.createElement('canvas');canvas.width=96;canvas.height=64;
canvas.getContext('2d').fillRect(0,0,50,50);
const jpeg=canvas.toDataURL('image/jpeg');
navigate(selected,'day');
if(window.probeVersion===212){
 state.mediaFolders.push({id:'album',name:'Альбом'});
 const video=new Blob([Uint8Array.from(atob(window.testClip),x=>x.charCodeAt(0))],{type:'video/webm'});
 for(const [id,blob] of [['image',await (await fetch(jpeg)).blob()],['video',video]]){
  await mediaPut({id,folder:'album',name:id,type:blob.type,blob,created:Date.now()});
 }
 if(!persist())throw Error('Seed failed');
 await vaultCheckpoint(true);
 // Simulate an empty visible album ONLY on the disposable emulator.
 await mediaRemove('image');await mediaRemove('video');
 state.notes[0].text='Запись до обновления';state.notes[0].title='Свежее название';
 if(!persist())throw Error('Note edit failed');
}else{
 const until=async fn=>{for(let i=0;i<200;i++){if(fn())return;await new Promise(r=>setTimeout(r,80))}throw Error(document.querySelector('#album-search')?.innerText||'No recovery UI')};
 if((await mediaQuery('album')).length)throw Error('Expected empty album');
 navigate(selected,'photos');$('album-find').click();
 await until(()=>$('album-restore')&&!$('album-restore').hidden);
 if((await mediaQuery('album')).length||$('album-search').innerText.includes('Скрытая'))throw Error('Scan changed data or revealed a private folder');
 $('album-restore').click();
 await until(()=>$('album-search').innerText.includes('Возвращено: 2'));
 $('album-search').close();
 const rows=await mediaQuery('album');
 if(rows.length!==2||await wishAsDataUrl(rows.find(r=>r.id==='image').blob)!==jpeg)throw Error('JPEG mismatch');
 if((await wishAsDataUrl(rows.find(r=>r.id==='video').blob)).split(',')[1]!==window.testClip)throw Error('Video mismatch');
 if(state.notes[0].title!=='Свежее название'||(await mediaQuery('probe')).length!==1)throw Error('Unexpected rollback');
}
if(window.agendaPaint){
 navigate('2026-10-11','day');
 const paper=$('agenda');
 document.querySelector('[data-color-open="13"]').click();
 document.querySelector('[data-pick-color="green"]').click();
 $('clear-day-open').click();
 await new Promise(resolve=>setTimeout(resolve,150));
 if(paper!==$('agenda')||slots()[13].color!=='green'||slots()[13].text!=='Проверка')throw Error('Task color failed');
 renderThemePicker();
 for(const id of ['silver','violet','silver']){
  document.querySelector('[data-theme-variant="'+id+'"]').click();
  if((state.prefs.colorTheme||state.prefs.variant)!==id||slots()[13].color!=='green')throw Error('Theme lost task color');
 }
}
if(window.probeVersion>=209){
 navigate(selected,'calendar');
 const click=s=>document.querySelector(s).click();
 const submit=name=>{$('cal-name').value=name;click('#calendar-list [type=submit]')};
 click('#calendar-switch');click('#cal-create');submit('Рабочий');
 const key=state.calendarId;
 if(!key||key==='main'||occupied(selected))throw Error('Calendar isolation');
 click('#calendar-switch');click('#calendar-list .cal-option:not([data-id=main]) .cal-edit');submit('Смены');
 if(state.calendarId!==key||state.calendarName!=='Смены')throw Error('Calendar rename');
 click('#calendar-switch');click('.cal-remove');click('.cal-danger');
 if(state.calendarId!=='main'||state.otherCalendars.length||slots('2026-10-11')[13].text!=='Проверка')throw Error('Calendar delete');
 navigate(selected,'day');
}
if(window.probeVersion>=213){
 const date='2026-10-11';
 if((await mediaQuery('album')).length!==2||await (await wishPhoto('get','check-video')).text()!=='original video bytes'||state.notes[0].title!=='Свежее название')throw Error('Media or note missing after theme change');

 navigate(date,'day');
 // Only in the isolated emulator: move the seeded day out of the active store.
 state.hourlyDays[date]=blankHourlyRows();
 if(!persist())throw Error('Test setup failed');
 render();
 $('day-find').click();
 for(let i=0;i<200&&!document.querySelector('#day-history details button');i++)await new Promise(r=>setTimeout(r,60));
 const restore=document.querySelector('#day-history details button');
 if(!restore)throw Error('Missing prior schedule');
 const confirmOld=window.confirm;
 try{window.confirm=()=>true;restore.click()}finally{window.confirm=confirmOld}
 if(slots(date)[13].text!=='Проверка'||state.notes[0].title!=='Свежее название')throw Error('Selective recovery failed');
}
if(window.probeVersion===213){
 navigate(iso(),'calendar');
 document.querySelector('.tabs [data-ice-action=today]').click();
 await new Promise(resolve=>requestAnimationFrame(()=>requestAnimationFrame(resolve)));
 const now=new Date(),minute=now.getHours()*60+now.getMinutes();
 const current=[...$('agenda').querySelectorAll('[data-end-minute]')].find(row=>+row.dataset.endMinute>minute);
 const bounds=current.getBoundingClientRect();
 if(Math.abs(bounds.left)>1||Math.abs(bounds.right-innerWidth)>1)throw Error('Day row has side gaps');
 if(selected!==iso()||bounds.top<$('agenda').getBoundingClientRect().top-1||bounds.bottom>document.querySelector('.tabs').getBoundingClientRect().top+1)throw Error('Current hour not visible');
}
