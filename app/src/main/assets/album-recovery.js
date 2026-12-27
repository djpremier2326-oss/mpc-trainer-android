/* Recover missing album entries only. Never import planner state or overwrite a media key. */
(()=>{
'use strict';
const native=window.AndroidFiles;
const activeName=()=>state.prefs?.mediaDatabase||'dayplan-note-media';
let callbacks=new Map();
window.albumReady=(token,data)=>{
 const done=callbacks.get(token);
 if(done){callbacks.delete(token);done(JSON.parse(data))}
 else native?.albumClose?.(token);
};
function readOldStore(name){
 return new Promise((resolve,reject)=>{
  const req=indexedDB.open(name);let missing=false;
  req.onupgradeneeded=()=>{missing=true;req.transaction.abort()};
  req.onerror=()=>missing?resolve([]):reject(req.error);
  req.onsuccess=()=>{
   const db=req.result;
   try{
    if(!db.objectStoreNames.contains('media')){resolve([]);return}
    const q=db.transaction('media','readonly').objectStore('media').getAll();
    q.onsuccess=()=>resolve(q.result);q.onerror=()=>reject(q.error);
   }catch(e){reject(e)}finally{db.close()}
  };
 });
}
async function archiveBlob(row,token,live){
 if(!Number.isSafeInteger(row.bytes)||row.bytes<1)throw Error('Размер файла не указан');
 const parts=[];
 for(let at=0;at<row.bytes;at+=196608){
  if(!live())throw Error('Остановлено');
  const n=Math.min(196608,row.bytes-at),raw=native.albumRead(token,row.file,at,n);
  if(!raw||raw==='!')throw Error('Не удалось проверить файл');
  const data=atob(raw);
  if(data.length!==n)throw Error('Файл прочитан не полностью');
  const part=new Uint8Array(n);for(let i=0;i<n;i++)part[i]=data.charCodeAt(i);
  parts.push(part);
  if(parts.length%6===0)await new Promise(r=>setTimeout(r,0));
 }
 return new Blob(parts,{type:row.type});
}
function insert(db,record){
 return new Promise((resolve,reject)=>{
  const tx=db.transaction('media','readwrite',{durability:'strict'});
  tx.oncomplete=()=>resolve();tx.onabort=()=>reject(tx.error);
  tx.objectStore('media').add(record);
 });
}
async function openSearch(){
 if(tab!=='photos'||$('album-search'))return;
 const dialog=document.createElement('dialog');dialog.id='album-search';
 dialog.innerHTML='<div class="dialog-head"><h2>Поиск файлов</h2><button aria-label="Закрыть">×</button></div><p role="status"></p><div class="album-results"></div><p class="dialog-note">Будут добавлены только недостающие файлы в выбранные папки. В старых копиях могут быть и удалённые ранее снимки.</p><button class="btn primary" id="album-restore" hidden>Вернуть выбранные</button><button class="btn" id="album-older" hidden>Искать дальше</button>';
 document.body.append(dialog);
 const dest=activeName(),live=()=>dialog.open&&tab==='photos'&&activeName()===dest;
 const status=dialog.querySelector('[role=status]'),results=dialog.querySelector('.album-results'),restore=$('album-restore'),next=$('album-older');
 let token=null,index=0,more=!!native?.albumOpen,changed=false,working=false,errors=0;
 const known=new Set(),matches=new Map(),folders=new Map(mediaVisibleFolders().map(f=>[f.id,f]));
 function release(){
  if(!token)return;
  const done=callbacks.get(token);callbacks.delete(token);done?.({end:true});
  native.albumClose(token);token=null;
 }
 dialog.querySelector('button').onclick=()=>dialog.close();
 dialog.onclose=()=>{
  release();dialog.remove();
  if(changed&&tab==='photos'){renderPhotos();document.dispatchEvent(new Event('planner-media-changed'))}
 };
 dialog.showModal();
 function collect(rows,sourceFolders){
  const hidden=new Set((sourceFolders||[]).filter(f=>f.hidden).map(f=>f.id));
  for(const row of rows){
   if(!row||typeof row.id!=='string'||known.has(row.id)||matches.has(row.id)||!folders.has(row.folder))continue;
   if(hidden.has(row.folder)&&!folders.get(row.folder).hidden)continue;
   if(!/^(image|video)\//.test(row.type)||!(row.blob?.size||row.bytes))continue;
   matches.set(row.id,row);
  }
 }
 function offer(source){
  results.replaceChildren();
  status.textContent=source+'. Найдено файлов: '+matches.size+'.';
  const counts=new Map();
  for(const r of matches.values())counts.set(r.folder,(counts.get(r.folder)||0)+1);
  for(const [id,count] of counts){
   const label=document.createElement('label'),input=document.createElement('input');
   input.type='checkbox';input.checked=true;input.value=id;
   label.append(input,document.createTextNode(folders.get(id).name+' · '+count));results.append(label);
  }
  restore.hidden=false;next.hidden=!more;working=false;
 }
 async function scan(first){
  if(working||!live())return;
  working=true;release();matches.clear();results.replaceChildren();restore.hidden=next.hidden=true;
  try{
   status.textContent='Проверяю папки на устройстве…';
   for(const r of await mediaQuery())known.add(r.id);
   if(first){
    const names=new Set(['dayplan-note-media']);
    try{for(const info of await indexedDB.databases?.()||[])if(info.name?.startsWith('dayplan-media-restored-'))names.add(info.name)}catch{errors++}
    for(const name of names){
     if(!live())return;
     if(name===dest)continue;
     try{collect(await readOldStore(name))}catch{errors++}
    }
    if(matches.size){offer('Хранилища приложения');return}
   }
   while(more&&live()){
    status.textContent='Проверяю локальную копию № '+(index+1)+'… Для больших архивов потребуется время.';
    token=crypto.randomUUID();
    const data=await new Promise(resolve=>{callbacks.set(token,resolve);native.albumOpen(token,index++)});
    if(!live())return;
    if(data.end){release();break}
    if(!Array.isArray(data.rows)){errors++;release();continue}
    more=!!data.more;collect(data.rows,data.folders);
    if(matches.size){offer('Копия от '+new Date(data.time).toLocaleString('ru-RU'));return}
    release();
   }
   status.textContent=(changed?'Других файлов для этих папок не найдено.':'В проверенных хранилищах не найдено недостающих файлов для видимых папок.')+
    (errors?' Не удалось прочитать источников: '+errors+'. Проверь свободное место.':'');
  }catch{status.textContent='Не удалось проверить хранилище. Закрой приложение и повтори поиск.'}
  finally{working=false}
 }
 next.onclick=()=>scan(false);
 restore.onclick=async()=>{
  if(working||!live())return;
  const ids=new Set([...results.querySelectorAll('input:checked')].map(n=>n.value));
  if(!ids.size){status.textContent='Выбери папку.';return}
  working=true;restore.hidden=next.hidden=true;results.replaceChildren();
  const rows=[...matches.values()].filter(r=>ids.has(r.folder));
  let saved=0,failed=0;
  try{
   const db=await mediaDB();
   for(const row of rows){
    if(!live())break;
    status.textContent='Возвращаю файл '+(saved+failed+1)+' из '+rows.length+'…';
    try{
     const {file,mime,bytes,blob,...metadata}=row;
     const original=blob||await archiveBlob(row,token,live);
     if(!original.size||!(await original.slice(-1).arrayBuffer()).byteLength)throw Error();
     if(!live()||!mediaVisibleFolders().some(f=>f.id===row.folder))break;
     await insert(db,{...metadata,blob:original});
     saved++;known.add(row.id);changed=true;
    }catch{failed++}
   }
   status.textContent='Возвращено: '+saved+' из '+rows.length+'.'+(failed?' Не удалось добавить: '+failed+'. Проверь свободное место.':'')+' Закрой это окно, чтобы увидеть папки.';
  }catch{status.textContent='Не удалось открыть хранилище для записи.'}
  finally{
   release();matches.clear();next.hidden=!more;working=false;
   if(changed&&live())renderPhotos();
  }
 };
 await scan(true);
}
document.addEventListener('click',e=>{if(e.target.closest('#album-find'))openSearch()});
})();
