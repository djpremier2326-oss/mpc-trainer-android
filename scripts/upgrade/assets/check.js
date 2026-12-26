if(state.notes[0]?.text!=='Запись до обновления'||slots('2026-10-11')[13].text!=='Проверка')throw Error('Text missing');
if(state.prefs.calendarDayNotes['2026-10-11'].text!=='Работа'||state.workout.exercises.pull.stage!==2)throw Error('Progress missing');
if(!state.mediaFolders[0].hidden||await (await mediaQuery('probe'))[0].blob.text()!=='original')throw Error('Album missing');
if(await (await wishPhoto('get','check-video')).text()!=='original video bytes')throw Error('Favorite missing');
if(typeof checkWishFiles!=='function'){
 // Create real, decodable media in the previous signed app.
 const canvas=document.createElement('canvas');canvas.width=96;canvas.height=64;
 canvas.getContext('2d').fillRect(0,0,50,50);
 const image=canvas.toDataURL('image/jpeg');
 const clip=new Blob([Uint8Array.from(atob(window.testClip),x=>x.charCodeAt(0))],{type:'video/webm'});
 await wishPhoto('put','real-video',clip);
 await wishPhoto('put','real-photo',image);
 state.wishes.push({id:'real-video',kind:'video',title:'',why:'',done:false,duration:1},
                   {id:'real-photo',title:'',why:'',done:false});
 if(!persist())throw Error('Seed failed');
 await vaultCheckpoint(true);
 // Damage only these disposable test records. Leave the protected copies intact.
 await wishLocalPhoto('delete','real-video');
 await wishLocalPhoto('put','real-photo',new Blob(['invalid'],{type:'image/jpeg'}));
 AndroidFiles.favoriteRemove('real-photo');
}else{
 const video=await wishPhoto('get','real-video');
 if(!video||window.testClip!==(await wishAsDataUrl(video)).split(',')[1])throw Error('Video recovery failed');
 const item=state.wishes.find(r=>r.id==='real-photo');
 const invalid=await wishPhoto('get',item.id);
 const good=await findPlayableFavorite(item,invalid,()=>true);
 if(!good||!await playableFavorite(item,await wishPhoto('get',item.id)))throw Error('Image recovery failed');
 if(!await playableFavorite({kind:'video'},video))throw Error('Video decode failed');
}
