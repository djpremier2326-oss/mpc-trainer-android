let wishPreviewUrls=[];
function wishReleasePreviewUrls(){for(const url of wishPreviewUrls)URL.revokeObjectURL(url);wishPreviewUrls=[]}
function wishImageSource(value){if(value instanceof Blob){const url=URL.createObjectURL(value);wishPreviewUrls.push(url);return url}return typeof value==='string'?value:''}
function wishPreviewNotice(img,message){let label=img.parentElement.querySelector('.wish-media-status');if(!message){label?.remove();return}if(!label){label=document.createElement('span');label.className='wish-media-status';label.setAttribute('role','status');img.parentElement.append(label)}label.textContent=message}
function wishLoadImage(img,src){return new Promise((resolve,reject)=>{const timer=setTimeout(()=>done(Error('Фото не загрузилось')),8000);function done(error){clearTimeout(timer);img.onload=null;img.onerror=null;error?reject(error):resolve()}img.onload=()=>done();img.onerror=()=>done(Error('Фото не загрузилось'));img.loading='eager';img.src=src})}
async function wishVideoPreview(media){const video=document.createElement('video'),url=media instanceof Blob?URL.createObjectURL(media):media;video.muted=true;video.playsInline=true;video.preload='auto';try{return await new Promise((resolve,reject)=>{const timer=setTimeout(()=>reject(Error('Превью видео не загрузилось')),10000);function capture(){try{if(!video.videoWidth||!video.videoHeight)throw Error();const c=document.createElement('canvas'),scale=Math.min(1,640/Math.max(video.videoWidth,video.videoHeight));c.width=Math.max(1,Math.round(video.videoWidth*scale));c.height=Math.max(1,Math.round(video.videoHeight*scale));c.getContext('2d').drawImage(video,0,0,c.width,c.height);clearTimeout(timer);resolve(c.toDataURL('image/jpeg',.7))}catch{clearTimeout(timer);reject(Error('Превью видео не загрузилось'))}}video.onloadeddata=()=>{if(Number.isFinite(video.duration)&&video.duration>.15){video.onseeked=capture;video.currentTime=Math.min(.25,video.duration/3)}else capture()};video.onerror=()=>{clearTimeout(timer);reject(Error('Не удалось прочитать видео'))};video.src=url})}finally{video.pause();video.removeAttribute('src');video.load();if(media instanceof Blob)URL.revokeObjectURL(url)}}
// A slow vault read is still useful. Release its queue slot, never discard the result.
async function wishLoadPreviews(rows,token){
 const pending=new Set(),all=[];
 for(const row of rows){
  if(token!==wishViewToken||tab!=='wishes')break;
  const img=document.querySelector('[data-wish-image="'+row.id+'"]');
  if(!img)continue;
  const current=()=>token===wishViewToken&&tab==='wishes'&&img.isConnected;
  let free;
  const slot=new Promise(resolve=>free=resolve);
  pending.add(slot);
  function release(){pending.delete(slot);free()}
  const slow=setTimeout(()=>{release();if(current())wishPreviewNotice(img,'Ищу файл в локальных копиях…')},1500);
  all.push((async()=>{
   wishPreviewNotice(img,'Загрузка…');
   if(row.kind==='video'&&row.poster){
    try{await wishLoadImage(img,row.poster);return}catch{}
   }
   if(!current())return;
   const media=await wishPhoto('get',row.id);
   if(!current())return;
   if(!media)throw Error('Файл недоступен');
   try{
    const src=row.kind==='video'?await wishVideoPreview(media):wishImageSource(media);
    if(current())await wishLoadImage(img,src);
   }catch{
    if(!current())return;
    const good=await findPlayableFavorite(row,media,current);
    if(!current())return;
    if(!good)throw Error('Нажми для проверки файла');
    await wishLoadImage(img,row.kind==='video'?await wishVideoPreview(good):wishImageSource(good));
   }
  })().then(()=>{if(current())wishPreviewNotice(img,'')},err=>{
   if(current())wishPreviewNotice(img,err.message||'Нажми для проверки файла');
  }).finally(()=>{clearTimeout(slow);release()}));
  if(pending.size>=4)await Promise.race(pending);
 }
 await Promise.all(all);
}
let wishDraftKind='photo',wishDraftPoster=null,wishDraftDuration=0,wishDraftUrl=null,wishDetailUrl=null;
let wishDraftPhoto=null,wishDraftId=null,wishViewToken=0,wishDraftVersion=0,wishPhotoRequest=0,wishDetailRequest=0;
function validWishes(rows){return Array.isArray(rows)&&rows.length<=100&&new Set(rows.map(x=>x?.id)).size===rows.length&&rows.every(x=>x&&/^[a-z0-9-]{1,100}$/.test(x.id)&&typeof x.title==='string'&&x.title.length<=120&&typeof x.why==='string'&&x.why.length<=2000&&typeof x.done==='boolean'&&(x.kind===undefined||x.kind==='photo'||x.kind==='video')&&(x.poster===undefined||(typeof x.poster==='string'&&x.poster.length<=400000&&/^data:image\/jpeg;base64,[A-Za-z0-9+/=]+$/.test(x.poster)))&&(x.duration===undefined||(Number.isFinite(x.duration)&&x.duration>0&&x.duration<=60))&&(x.photo===undefined||(typeof x.photo==='string'&&(x.kind==='video'?x.photo.length<=28000000&&/^data:video\/(mp4|webm|3gpp|quicktime|x-m4v);base64,[A-Za-z0-9+/=]+$/.test(x.photo):x.photo.length<=400000&&/^data:image\/jpeg;base64,[A-Za-z0-9+/=]+$/.test(x.photo)))))}
function wishAsDataUrl(blob){return new Promise((resolve,reject)=>{const r=new FileReader();r.onload=()=>resolve(r.result);r.onerror=()=>reject(Error('Не удалось прочитать видео'));r.readAsDataURL(blob)})}
function releaseWishUrl(which){const key=which==='draft'?wishDraftUrl:wishDetailUrl;if(key)URL.revokeObjectURL(key);if(which==='draft')wishDraftUrl=null;else wishDetailUrl=null}
async function prepareWishVideo(file){
 if(file.size>20000000)throw Error('Видео должно быть до 20 МБ');
 if(!/^video\/(mp4|webm|3gpp|quicktime|x-m4v)$/.test(file.type))throw Error('Выбери видео MP4, WebM или MOV');
 const video=document.createElement('video'),url=URL.createObjectURL(file);video.muted=true;video.playsInline=true;video.preload='auto';
 try{return await new Promise((resolve,reject)=>{
  const timeout=setTimeout(()=>reject(Error('Не удалось открыть видео. Попробуй MP4')),15000);
  const fail=message=>{clearTimeout(timeout);reject(Error(message))};
  video.onerror=()=>fail('Телефон не смог открыть это видео. Попробуй MP4');
  video.onloadedmetadata=()=>{if(!Number.isFinite(video.duration)||video.duration<=0||video.duration>60){fail('Добавь короткое видео до 1 минуты');return}if(!video.videoWidth||!video.videoHeight)fail('Не удалось прочитать видео')};
  video.onloadeddata=()=>{if(!Number.isFinite(video.duration)||video.duration<=0||video.duration>60)return;try{const canvas=document.createElement('canvas'),scale=Math.min(1,640/Math.max(video.videoWidth,video.videoHeight));canvas.width=Math.max(1,Math.round(video.videoWidth*scale));canvas.height=Math.max(1,Math.round(video.videoHeight*scale));canvas.getContext('2d').drawImage(video,0,0,canvas.width,canvas.height);clearTimeout(timeout);resolve({blob:file,poster:canvas.toDataURL('image/jpeg',.7),duration:video.duration})}catch{fail('Не удалось подготовить превью видео')}};
  video.src=url;
 })}finally{video.pause();video.removeAttribute('src');video.load();URL.revokeObjectURL(url)}
}

// Keep the database identity captured throughout each operation. Metadata imports must
// never redirect reads away from files that have already committed.
function wishDatabaseName(){return state.prefs?.wishDatabase||'black-deeds-wish-photos'}
function wishPhotoDb(name=wishDatabaseName()){return new Promise((resolve,reject)=>{const r=indexedDB.open(name,1);r.onupgradeneeded=()=>{if(!r.result.objectStoreNames.contains('photos'))r.result.createObjectStore('photos')};r.onsuccess=()=>resolve(r.result);r.onerror=()=>reject(r.error)})}
function wishDatabaseOperation(db,action,id,value){return new Promise((resolve,reject)=>{const tx=db.transaction('photos',action==='get'?'readonly':'readwrite',action==='get'?{}:{durability:'strict'}),store=tx.objectStore('photos');const r=action==='get'?store.get(id):action==='put'?store.put(value,id):store.delete(id);let result;r.onsuccess=()=>result=r.result;tx.oncomplete=()=>resolve(result);tx.onerror=tx.onabort=()=>reject(tx.error||Error('Фото не сохранено'))})}
async function wishExistingDatabases(){
 const names=new Set(['black-deeds-wish-photos']);
 if(indexedDB.databases)for(const db of await indexedDB.databases())if(db.name?.startsWith('dayplan-wishes-restored-'))names.add(db.name);
 return [...names];
}
function wishOpenExisting(name){return new Promise((resolve,reject)=>{const r=indexedDB.open(name);let absent=false;r.onupgradeneeded=()=>{absent=true;r.transaction.abort()};r.onerror=()=>absent?resolve(null):reject(r.error);r.onsuccess=()=>{const db=r.result;if(!db.objectStoreNames.contains('photos')){db.close();resolve(null)}else resolve(db)}})}
const favoriteTransfers=new Map(),favoriteRecoveries=new Map();
window.favoriteDone=(token,result)=>favoriteTransfers.get(token)?.(result);
function favoriteTransfer(token,id,type='',size=0){
 return new Promise((resolve,reject)=>{
  const timer=setTimeout(()=>{favoriteTransfers.delete(token);reject(Error('Нет ответа от хранилища'))},180000);
  favoriteTransfers.set(token,result=>{clearTimeout(timer);favoriteTransfers.delete(token);resolve(result)});
  try{AndroidFiles.favoriteTransfer(token,id,type,size)}catch(err){clearTimeout(timer);favoriteTransfers.delete(token);reject(err)}
 });
}
async function mirrorFavorite(id,value){
 if(!window.AndroidFiles?.favoriteTransfer)return;
 const token=crypto.randomUUID(),file=value instanceof Blob?value:await (await fetch(value)).blob();
 if(!file.size)throw Error('Файл пуст');
 try{
  for(let offset=0;offset<file.size;offset+=196608){
   const part=await wishAsDataUrl(file.slice(offset,offset+196608));
   if(!AndroidFiles.favoriteAppend(token,offset,part.split(',')[1]))throw Error('Не удалось записать файл. Проверь свободное место');
  }
  if(await favoriteTransfer(token,id,file.type,file.size)!=='ok')throw Error('Не удалось защитить файл. Проверь свободное место');
 }finally{AndroidFiles.favoriteClear(token)}
}
async function readFavoriteCopy(id,cursor=0){
 const token=crypto.randomUUID();
 try{
  const result=await favoriteTransfer(token,id,'',-cursor);
  if(!result)return;
  const {mime,start,size,next}=JSON.parse(result),parts=[];
  for(let offset=0;offset<size;offset+=196608){
   const n=Math.min(196608,size-offset),text=atob(AndroidFiles.favoriteRead(token,start+offset,n));
   if(text.length!==n)throw Error('Копия прочитана не полностью');
   const part=new Uint8Array(n);for(let i=0;i<n;i++)part[i]=text.charCodeAt(i);
   parts.push(part);
   if(parts.length%8===0)await new Promise(r=>setTimeout(r,0));
  }
  return {file:new Blob(parts,{type:mime}),next};
 }finally{AndroidFiles.favoriteClear(token)}
}
// Keep the previous bytes intact and prefer a repaired copy for this database only.
const repairedKey=id=>'repair:'+id;
async function rememberFavorite(id,name,file){
 if(name!==wishDatabaseName()||!state.wishes?.some(w=>w.id===id))return false;
 try{
  const db=await wishPhotoDb(name);
  try{await wishDatabaseOperation(db,'put',repairedKey(id),file)}finally{db.close()}
  return true;
 }catch{toast('Файл открыт из копии. Проверь свободное место');return false}
}
let readQueue=Promise.resolve();
async function recoverFavorite(id,name=wishDatabaseName()){
 if(!window.AndroidFiles?.favoriteTransfer||!state.wishes?.some(w=>w.id===id))return;
 const key=name+':'+id;
 if(favoriteRecoveries.has(key))return favoriteRecoveries.get(key);
 const job=readQueue.then(async()=>{
  if(wishDatabaseName()!==name||!state.wishes?.some(w=>w.id===id))return;
  const copy=await readFavoriteCopy(id);
  if(!copy||wishDatabaseName()!==name||!state.wishes?.some(w=>w.id===id))return;
  await rememberFavorite(id,name,copy.file);
  return copy.file;
 });
 readQueue=job.catch(()=>{});
 favoriteRecoveries.set(key,job);
 try{return await job}finally{favoriteRecoveries.delete(key)}
}
async function playableFavorite(item,file){
 if(!file)return false;
 try{
  if(item.kind==='video')await wishVideoPreview(file);
  else{
   const blob=file instanceof Blob?file:await (await fetch(file)).blob();
   const bitmap=await createImageBitmap(blob);bitmap.close();
  }
  return true;
 }catch{return false}
}
async function findPlayableFavorite(item,failed,active){
 const id=item.id,name=wishDatabaseName();
 const live=()=>active()&&name===wishDatabaseName()&&state.wishes?.some(w=>w.id===id);
 async function accept(file){
  if(!file||!live()||!await playableFavorite(item,file)||!live())return;
  await rememberFavorite(id,name,file);return file;
 }
 // Detached IndexedDB blobs can sometimes still be read as standalone bytes.
 if(failed instanceof Blob&&failed.size)try{
  const bytes=await failed.arrayBuffer();
  const copy=await accept(new Blob([bytes],{type:failed.type}));if(copy)return copy;
 }catch{}
 let names=[name];
 try{names.push(...await wishExistingDatabases())}catch{}
 for(const source of new Set(names)){
  if(!live())return;
  try{
   const db=await wishOpenExisting(source);if(!db)continue;
   let file;try{file=await wishDatabaseOperation(db,'get',id)}finally{db.close()}
   const good=await accept(file);if(good)return good;
  }catch{}
 }
 if(!window.AndroidFiles?.favoriteTransfer)return;
 for(let cursor=0;live();){
  const copy=await readFavoriteCopy(id,cursor);if(!copy)return;
  const good=await accept(copy.file);if(good)return good;
  if(!(copy.next>cursor))return;
  cursor=copy.next;
 }
}
async function wishPhoto(action,id,value){
 if(action==='put')await mirrorFavorite(id,value);
 if(action==='delete'){
  await wishLocalPhoto(action,id);
  window.AndroidFiles?.favoriteRemove?.(id);return;
 }
 if(action!=='get')return wishLocalPhoto(action,id,value);
 const name=wishDatabaseName();
 try{
  const result=await wishLocalPhoto(action,id);
  if(result instanceof Blob){
   if(result.size&& (await result.slice(-1).arrayBuffer()).byteLength===1)return result;
  }else if(result)return result;
 }catch(error){if(!window.AndroidFiles?.favoriteTransfer)throw error}
 return recoverFavorite(id,name);
}
async function wishLocalPhoto(action,id,value){
 if(action==='put'&&value instanceof Blob){const bytes=await value.arrayBuffer();if(bytes.byteLength!==value.size)throw Error('Файл прочитан не полностью');value=new Blob([bytes],{type:value.type})}
 const name=wishDatabaseName(),db=await wishPhotoDb(name);
 try{
  if(action==='get'){
   const repaired=await wishDatabaseOperation(db,'get',repairedKey(id));
   if(repaired instanceof Blob&&repaired.size){
    try{if((await repaired.slice(-1).arrayBuffer()).byteLength===1)return repaired}catch{}
   }else if(typeof repaired==='string'&&repaired)return repaired;
  }
  const result=await wishDatabaseOperation(db,action,id,value);
  if(action==='put')await wishDatabaseOperation(db,'delete',repairedKey(id));
  if(action!=='get'||(result instanceof Blob?result.size>0:!!result))return result;
  // Resolve only this exact card ID in existing private favorite stores. Do not
  // recreate cards, inspect public albums or change the selected database.
  for(const otherName of await wishExistingDatabases()){
   if(otherName===name)continue;
   const other=await wishOpenExisting(otherName);if(!other)continue;
   let found;try{found=await wishDatabaseOperation(other,'get',id)}finally{other.close()}
   if(found instanceof Blob?found.size>0:!!found){await wishDatabaseOperation(db,'put',id,found);return found}
  }
  return undefined;
 }finally{db.close()}
}
async function wishesForBackup(){const rows=[];let size=0;for(const wish of state.wishes||[]){const photo=await wishPhoto('get',wish.id);if(!photo)throw Error('Не удалось прочитать файл желания');size+=JSON.stringify(wish).length+(photo instanceof Blob?Math.ceil(photo.size/3)*4+100:photo.length);if(size>45000000)throw Error('Фото и видео слишком много для одной копии: предел 50 МБ');rows.push({...wish,photo:photo instanceof Blob?await wishAsDataUrl(photo):photo})}return rows}
async function importWishPhotos(data){
 if(!data.wishes)return;
 // Stage every file in one new store, including legacy rows without inline bytes.
 // Publish its name only after all writes succeed; leave the current store intact.
 const name='dayplan-wishes-restored-'+crypto.randomUUID(),db=await wishPhotoDb(name),rows=[];
 try{for(const item of data.wishes){let media=item.photo;if(media&&item.kind==='video')media=await(await fetch(media)).blob();if(!media)media=await wishPhoto('get',item.id);if(!media)throw Error('В копии отсутствуют файлы избранного');const row={...item,id:crypto.randomUUID()};delete row.photo;await wishDatabaseOperation(db,'put',row.id,media);rows.push(row)}}finally{db.close()}
 data.prefs={...data.prefs,wishDatabase:name};data.wishes=rows;
}
function wishCommit(rows){const old=state.wishes;state.wishes=rows;if(persist())return true;state.wishes=old;toast('Не удалось сохранить желания');return false}
function wishDialogs(){if($('wish-editor'))return;const box=document.createElement('div');box.innerHTML=`<dialog id="wish-editor"><form id="wish-form"><div class="dialog-head"><h2>Моё желание</h2><button type="button" data-close="wish-editor" aria-label="Закрыть">×</button></div><label class="wish-photo-pick">Выбрать фото или видео с телефона<input id="wish-file" type="file" accept="image/*,video/*" multiple><img id="wish-draft-image" alt="Выбранное фото" hidden></label><video id="wish-draft-video" controls playsinline preload="metadata" hidden></video><label class="field">Название · необязательно<input name="title" maxlength="120" placeholder="Необязательно"></label><label class="field">Подпись · необязательно<textarea name="why" maxlength="2000" placeholder="Что изменится в моей жизни, когда это появится?"></textarea></label><p id="wish-error" role="status"></p><div class="dialog-actions"><button class="btn primary" id="wish-save">Сохранить</button></div></form></dialog><dialog id="wish-detail"><div id="wish-detail-content"></div></dialog>`;document.body.append(box)}
async function editWish(id){wishDialogs();const version=++wishDraftVersion;++wishPhotoRequest;const item=(state.wishes||[]).find(x=>x.id===id);wishDraftId=item?.id||null;wishDraftPhoto=null;wishDraftKind=item?.kind||'photo';wishDraftPoster=item?.poster||null;wishDraftDuration=item?.duration||0;releaseWishUrl('draft');const draftVideo=$('wish-draft-video');draftVideo.pause();draftVideo.removeAttribute('src');draftVideo.hidden=true;const form=$('wish-form');form.elements.title.value=item?.title||'';form.elements.why.value=item?.why||'';$('wish-file').multiple=!item;$('wish-file').value='';$('wish-error').textContent='';$('wish-draft-image').hidden=true;$('wish-save').disabled=!!item;$('wish-editor').showModal();if(!item)$('wish-file').click();try{if(item){const photo=await wishPhoto('get',id);if(version!==wishDraftVersion)return;wishDraftPhoto=photo||null;if(photo){if(wishDraftKind==='video'){wishDraftUrl=photo instanceof Blob?URL.createObjectURL(photo):null;draftVideo.src=wishDraftUrl||photo;draftVideo.hidden=false}else{wishDraftUrl=photo instanceof Blob?URL.createObjectURL(photo):null;$('wish-draft-image').src=wishDraftUrl||photo;$('wish-draft-image').hidden=false}}}}catch{$('wish-error').textContent='Не удалось прочитать фото'}finally{if(version===wishDraftVersion)$('wish-save').disabled=false}}
function shuffledWishRows(rows){
 const result=rows.slice();
 for(const done of [false,true]){
  const places=rows.map((x,i)=>x.done===done?i:-1).filter(i=>i>=0);
  if(places.length<2)continue;
  const group=places.map(i=>rows[i]);
  for(let i=group.length-1;i>0;i--){const j=Math.floor(Math.random()*(i+1));[group[i],group[j]]=[group[j],group[i]]}
  if(group.every((x,i)=>x.id===rows[places[i]].id))group.push(group.shift());
  places.forEach((index,i)=>result[index]=group[i]);
 }
 return result;
}
function shuffleWishes(){
 const rows=state.wishes||[];
 if(![false,true].some(done=>rows.filter(x=>x.done===done).length>1))return false;
 return wishCommit(shuffledWishRows(rows));
}
async function renderWishes(){wishReleasePreviewUrls();const token=++wishViewToken;$('title').textContent='Мои желания';$('subtitle').textContent='Помни, ради чего ты стараешься';const rows=state.wishes||[];$('view').innerHTML=`<section class="wishes-page"><div class="wishes-heading"><h2>Всё начинается с мечты</h2><div class="wishes-heading-actions"><button type="button" class="btn" data-recheck-wishes>Проверить файлы</button><button class="btn primary" data-wish-add>+ Добавить</button><button class="btn wish-shuffle" data-wish-shuffle aria-label="Перемешать фотографии" title="Перемешать фотографии" ${[false,true].some(done=>rows.filter(x=>x.done===done).length>1)?'':'disabled'}><svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M3 6h3c5 0 7 12 12 12h3m-4-4 4 4-4 4M3 18h3c2 0 3.5-2 5-5M14 8c1-1.2 2.5-2 4-2h3m-4-4 4 4-4 4"/></svg></button></div></div>${!rows.length?'<div class="wish-empty"><strong>Представь, что это уже твоё</strong><p>Добавь фото или короткое видео своей мечты. Подпись — по желанию.</p><button class="btn primary" data-wish-add>Добавить первое желание</button></div>':''}${[false,true].map(done=>{const group=rows.filter(x=>x.done===done);return group.length?`${done?'<h3>Уже получилось ✓</h3>':''}<div class="wish-grid">${group.map(x=>`<article class="wish-card"><button class="wish-open" data-wish-open="${x.id}" aria-label="${esc(x.title||(x.kind==='video'?'Открыть видео':'Открыть фото'))}"><div class="wish-image">${x.kind==='video'?'<span class="wish-play" aria-hidden="true">▶</span>':''}<img data-wish-image="${x.id}" alt="${esc(x.title)}" loading="eager" decoding="async"></div><div class="wish-copy"><small>${x.done?'ИСПОЛНЕНО':'МОЁ ЖЕЛАНИЕ'}</small><h3>${esc(x.title)}</h3><p>${esc(x.why)}</p></div></button><div class="wish-actions"><button class="btn" data-wish-done="${x.id}">${x.done?'Вернуть в желания':'✓ Исполнено'}</button><button class="btn" data-wish-edit="${x.id}" aria-label="Изменить">✎</button><button class="btn" data-wish-up="${x.id}" aria-label="Выше">↑</button><button class="btn" data-wish-down="${x.id}" aria-label="Ниже">↓</button><button class="btn" data-wish-delete="${x.id}" aria-label="Удалить">×</button></div></article>`).join('')}</div>`:''}).join('')}</section>`;await wishLoadPreviews(rows,token)}
async function showWish(id){wishDialogs();const request=++wishDetailRequest;const item=(state.wishes||[]).find(x=>x.id===id);if(!item)return;
 if(request!==wishDetailRequest||tab!=='wishes')return;releaseWishUrl('detail');$('wish-detail-content').innerHTML=`<div class="dialog-head"><h2>${esc(item.title)}</h2><button data-close="wish-detail" aria-label="Закрыть">×</button></div>${item.kind==='video'?'<video class="wish-detail-video" controls playsinline preload="metadata"></video>':'<img class="wish-detail-image" alt="">'}<p class="wish-why">${esc(item.why)}</p><button class="btn primary" data-close="wish-detail">${item.done?'У меня получилось':'Я к этому иду'}</button>`;
 const dialog=$('wish-detail'),player=dialog.querySelector('video,img'),status=document.createElement('p');
 const save=document.createElement('button');save.className='btn';save.textContent='Сохранить на телефон';save.hidden=true;
 const retry=document.createElement('button');retry.className='btn';retry.textContent='Проверить ещё раз';retry.hidden=true;
 player.after(status,save,retry);
 status.setAttribute('role','status');status.textContent='Открываю файл…';
 player.hidden=true;dialog.dataset.photoId=id;if(!dialog.open)dialog.showModal();
 const active=()=>dialog.open&&request===wishDetailRequest&&tab==='wishes';
 let currentFile=null,attempted=false;
 save.onclick=async()=>{if(!currentFile)return;save.disabled=true;try{await window.saveFavoriteFile(currentFile)}catch{status.textContent='Не удалось прочитать файл для сохранения'}finally{save.disabled=false}};
 retry.onclick=()=>showWish(id);
 function missing(message){
  player.hidden=true;retry.hidden=false;status.textContent=message;
  if(currentFile)status.textContent+=' Можно сохранить файл и попробовать открыть во внешнем приложении.';
 }
 function display(file){
  currentFile=file;save.hidden=false;player.hidden=false;
  releaseWishUrl('detail');
  wishDetailUrl=file instanceof Blob?URL.createObjectURL(file):null;
  player.src=wishDetailUrl||file;
 }
 player.onerror=async()=>{
  if(!active())return;
  if(!attempted){
   attempted=true;status.textContent='Проверяю другие копии…';
   try{const backup=await findPlayableFavorite(item,currentFile,active);
    if(!active())return;
    if(backup){display(backup);return}
   }catch{}
  }
  if(active())missing('Не удалось воспроизвести файл в приложении.');
 };
 player.onloadeddata=player.onload=player.onloadedmetadata=()=>{
  if(active())status.textContent=attempted?'Открыто из проверенной копии.':'';
 };
 const slow=setTimeout(()=>{if(active())status.textContent='Проверяю локальные копии. Это может занять несколько минут…'},1500);
 try{
  const file=await wishPhoto('get',id);
  if(!active())return;
  if(file)display(file);
  else missing('Для этой карточки файл не найден в доступных копиях. Карточка сохранена.');
 }catch{if(active())missing('Не удалось завершить поиск. Проверь свободное место и повтори.')}
 finally{clearTimeout(slow)}
}
document.addEventListener('change',async e=>{if(e.target.id!=='wish-file')return;const file=e.target.files[0];if(!file)return;const version=wishDraftVersion,request=++wishPhotoRequest;$('wish-save').disabled=true;$('wish-error').textContent='Подготавливаю файл…';try{if(file.type.startsWith('video/')){const result=await prepareWishVideo(file);if(version!==wishDraftVersion||request!==wishPhotoRequest||!$('wish-editor').open)return;releaseWishUrl('draft');wishDraftPhoto=result.blob;wishDraftKind='video';wishDraftPoster=result.poster;wishDraftDuration=result.duration;wishDraftUrl=URL.createObjectURL(result.blob);$('wish-draft-image').hidden=true;$('wish-draft-video').src=wishDraftUrl;$('wish-draft-video').hidden=false;$('wish-error').textContent='';return}if(!file.type.startsWith('image/')||file.size>30000000)throw Error('Выбери изображение размером до 30 МБ');const bitmap=await createImageBitmap(file,{resizeWidth:1200,resizeQuality:'high'});let photo;try{const canvas=document.createElement('canvas');const ratio=Math.min(1,1200/Math.max(bitmap.width,bitmap.height));canvas.width=Math.max(1,Math.round(bitmap.width*ratio));canvas.height=Math.max(1,Math.round(bitmap.height*ratio));canvas.getContext('2d').drawImage(bitmap,0,0,canvas.width,canvas.height);photo=canvas.toDataURL('image/jpeg',.78);if(photo.length>400000)photo=canvas.toDataURL('image/jpeg',.45);if(photo.length>400000)throw Error('Выбери фото меньшего размера')}finally{bitmap.close()}if(version!==wishDraftVersion||request!==wishPhotoRequest||!$('wish-editor').open)return;releaseWishUrl('draft');$('wish-draft-video').pause();$('wish-draft-video').removeAttribute('src');$('wish-draft-video').hidden=true;wishDraftKind='photo';wishDraftPoster=null;wishDraftDuration=0;wishDraftPhoto=photo;$('wish-draft-image').src=photo;$('wish-draft-image').hidden=false;$('wish-error').textContent=''}catch(error){if(version===wishDraftVersion&&request===wishPhotoRequest)$('wish-error').textContent=error.message||'Не удалось открыть фото'}finally{if(version===wishDraftVersion&&request===wishPhotoRequest)$('wish-save').disabled=false}});
document.addEventListener('submit',async e=>{if(e.target.id!=='wish-form')return;e.preventDefault();if(!wishDraftPhoto){$('wish-error').textContent='Сначала выбери фото или видео';return}const title=e.target.elements.title.value.trim(),why=e.target.elements.why.value.trim();const prior=wishDraftId,id=crypto.randomUUID(),rows=(state.wishes||[]).slice(),index=rows.findIndex(x=>x.id===prior);if(index<0&&rows.length>=100){$('wish-error').textContent='Можно сохранить до 100 желаний';return}$('wish-save').disabled=true;try{await wishPhoto('put',id,wishDraftPhoto);
 if(rows.length!==(state.wishes||[]).length||rows.some((row,i)=>row!==state.wishes[i]))throw Error('Список изменился. Повтори сохранение');
 const item={id,title,why,done:index>=0?rows[index].done:false,...(wishDraftKind==='video'?{kind:'video',poster:wishDraftPoster,duration:wishDraftDuration}:{})};if(index>=0)rows[index]=item;else rows.push(item);if(!wishCommit(rows))throw Error('Не удалось сохранить запись');if(prior)wishPhoto('delete',prior).catch(()=>{});$('wish-editor').close();if(tab==='wishes')renderWishes()}catch(error){if(!state.wishes?.some(w=>w.id===id))await wishPhoto('delete',id).catch(()=>{});$('wish-error').textContent=error.message}finally{$('wish-save').disabled=false}});
document.addEventListener('click',async e=>{const b=e.target.closest('button');if(!b)return;try{if(b.hasAttribute('data-recheck-wishes'))return checkWishFiles(b);if(b.hasAttribute('data-wish-shuffle')){if(shuffleWishes())renderWishes();return}if(b.hasAttribute('data-wish-add'))return editWish();if(b.dataset.wishEdit)return editWish(b.dataset.wishEdit);if(b.dataset.wishOpen)return await showWish(b.dataset.wishOpen);const rows=(state.wishes||[]).map(x=>({...x}));const id=b.dataset.wishDone||b.dataset.wishDelete||b.dataset.wishUp||b.dataset.wishDown;if(!id)return;const i=rows.findIndex(x=>x.id===id);if(i<0)return;if(b.dataset.wishDelete){if(!confirm(rows[i].title?'Удалить желание «'+rows[i].title+'»?':rows[i].kind==='video'?'Удалить видео?':'Удалить фотографию?'))return;rows.splice(i,1)}else if(b.dataset.wishDone)rows[i].done=!rows[i].done;else{const group=rows.map((x,index)=>({x,index})).filter(v=>v.x.done===rows[i].done),at=group.findIndex(v=>v.index===i),other=group[at+(b.dataset.wishUp?-1:1)];if(!other)return;[rows[i],rows[other.index]]=[rows[other.index],rows[i]]}if(wishCommit(rows)){renderWishes();if(b.dataset.wishDelete)await wishPhoto('delete',id)}}catch{toast('Не удалось выполнить действие')}});

function stopWishVideos(){document.querySelectorAll('#wish-editor video,#wish-detail video').forEach(v=>v.pause());}
document.addEventListener('close',e=>{if(e.target.id==='wish-editor'){++wishDraftVersion;++wishPhotoRequest;stopWishVideos();releaseWishUrl('draft')}if(e.target.id==='wish-detail'){++wishDetailRequest;stopWishVideos();releaseWishUrl('detail')}},true);
document.addEventListener('visibilitychange',()=>{if(document.visibilityState!=='visible')stopWishVideos()});

async function checkWishFiles(button){
 const rows=[...(state.wishes||[])],token=wishViewToken;
 const active=()=>button.isConnected&&tab==='wishes'&&token===wishViewToken;
 const status=document.createElement('p');status.setAttribute('role','status');
 document.getElementById('wish-check-result')?.remove();status.id='wish-check-result';
 button.closest('.wishes-heading').after(status);button.disabled=true;
 let opened=0,fromCopy=0;
 try{
  for(const [index,row] of rows.entries()){
   if(!active())return;
   status.textContent='Проверяю '+(index+1)+' из '+rows.length+'…';
   const img=document.querySelector('[data-wish-image="'+row.id+'"]');
   try{
    let file=await wishPhoto('get',row.id);
    if(!active())return;
    if(!file)throw Error();
    if(!await playableFavorite(row,file)){
     file=await findPlayableFavorite(row,file,active);if(!file)throw Error();
     fromCopy++;
    }
    if(!active())return;
    opened++;
    wishPreviewNotice(img,'');
    if(!img.naturalWidth)await wishLoadPreviews([row],token);
   }catch{if(active())wishPreviewNotice(img,'Не открылось · нажми для проверки')}
  }
  status.textContent='Открылось '+opened+' из '+rows.length+'. Из других копий после ошибки — '+fromCopy+'. Не открылось — '+(rows.length-opened)+'.';
 }finally{button.disabled=false}
}
