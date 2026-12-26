if(state.notes[0]?.text!=='Запись до обновления'||slots('2026-10-11')[13].text!=='Проверка')throw Error('Text missing');
if(state.prefs.calendarDayNotes['2026-10-11'].text!=='Работа'||state.workout.exercises.pull.stage!==2)throw Error('Progress missing');
if(!state.mediaFolders[0].hidden||await (await mediaQuery('probe'))[0].blob.text()!=='original')throw Error('Album missing');
if(await (await wishPhoto('get','check-video')).text()!=='original video bytes')throw Error('Favorite missing');
if(typeof WADE==='object'){
 if(state.workout.exercises.wadePush.stage!==3||state.workout.session?.exercise!=='wadePush'||!state.workout.session.done[0])throw Error('Legacy workout lost');
 if(await (await wishPhoto('get','second')).text()!=='second video bytes')throw Error('198 video missing');
 navigate(iso(),'calendar');
 if(!document.querySelector('.cal-cell[aria-current=date]'))throw Error('Missing calendar marker');
 window.openWorkout();
 if(!document.querySelector('.wd-set button[aria-pressed=true]'))throw Error('Session resume failed');
}else if(typeof wishLocalPhoto==="function"){
 state.workout.exercises.wadePush.stage=3;
 state.workout.session=workoutSession('wadePush');
 state.workout.session.done[0]=true;
 await wishLocalPhoto('delete','check-video');
 if(await (await wishPhoto('get','check-video')).text()!=='original video bytes')throw Error('Archive recovery failed');
 const data=new Blob(['second video bytes'],{type:'video/mp4'});
 await wishPhoto('put','second',data);
 state.wishes.push({id:'second',kind:'video',duration:2,title:'',why:'',done:false});
 if(!persist())throw Error('New state not saved');
 await wishLocalPhoto('delete','second');
 if(await (await wishPhoto('get','second')).text()!=='second video bytes')throw Error('Independent copy failed');
}
