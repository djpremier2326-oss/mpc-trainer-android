if(state.notes[0]?.text!=='Запись до обновления'||slots('2026-10-11')[13].text!=='Проверка')throw Error('Text missing');
if(state.prefs.calendarDayNotes['2026-10-11'].text!=='Работа'||state.workout.exercises.pull.stage!==2)throw Error('Progress missing');
if(!state.mediaFolders[0].hidden||await (await mediaQuery('probe'))[0].blob.text()!=='original')throw Error('Album missing');
if(await (await wishPhoto('get','check-video')).text()!=='original video bytes')throw Error('Favorite missing');
if(typeof wishLocalPhoto==="function"){
 await wishLocalPhoto('delete','check-video');
 if(await (await wishPhoto('get','check-video')).text()!=='original video bytes')throw Error('Archive recovery failed');
 const data=new Blob(['second video bytes'],{type:'video/mp4'});
 await wishPhoto('put','second',data);
 state.wishes.push({id:'second',kind:'video',duration:2,title:'',why:'',done:false});
 if(!persist())throw Error('New state not saved');
 await wishLocalPhoto('delete','second');
 if(await (await wishPhoto('get','second')).text()!=='second video bytes')throw Error('Independent copy failed');
}
