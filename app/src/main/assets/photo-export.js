(()=>{
'use strict';
let pending=null,hold=null,suppress=null,suppressUntil=0,exporting=false;
function dialog(){let box=$('photo-actions');if(box)return box;box=document.createElement('dialog');box.id='photo-actions';box.setAttribute('aria-labelledby','photo-actions-title');box.innerHTML='<div class="dialog-head"><h2 id="photo-actions-title">Фотография</h2><button type="button" data-photo-actions-close aria-label="Закрыть">×</button></div><div class="photo-action-buttons"><button type="button" class="btn primary" id="photo-save-phone">Сохранить на телефон</button><button type="button" class="btn" id="photo-select-files">Выбрать фотографии</button><button type="button" class="btn" data-photo-actions-close>Отмена</button></div>';document.body.append(box);box.addEventListener('cancel',e=>{if(exporting)e.preventDefault()});box.addEventListener('click',e=>{if(e.target.closest('[data-photo-actions-close]'))box.close();if(e.target.closest('#photo-select-files')){const select=pending?.select;box.close();select?.(true)}if(e.target.closest('#photo-save-phone'))save()});return box}
async function show(item,select){const box=dialog();pending={...item,select};$('photo-select-files').hidden=!select;$('photo-save-phone').disabled=false;if(!box.open)box.showModal()}
window.photoHoldAction=async function(id,select){const folder=mediaFolderActive;try{const item=(await mediaQuery(folder)).find(x=>x.id===id);if(!item||folder!==mediaFolderActive||tab!=='photos')return;if(!item.type?.startsWith('image/')){select?.(false);return}await show({blob:item.blob,mime:item.type},select)}catch{toast('Не удалось прочитать фотографию')}};
async function favorite(id){const item=(state.wishes||[]).find(x=>x.id===id);if(!item||item.kind==='video')return;try{const media=await wishPhoto('get',id);if(!media)throw Error();const blob=media instanceof Blob?media:await (await fetch(media)).blob();await show({blob,mime:blob.type||'image/jpeg'})}catch{toast('Не удалось прочитать фотографию')}}
const originalShowWish=showWish;showWish=async function(id){await originalShowWish(id);if($('wish-detail'))$('wish-detail').dataset.photoId=id};
window.saveFavoriteFile=async file=>{
 const blob=file instanceof Blob?file:await (await fetch(file)).blob();
 if(!blob.size)throw Error('Файл не прочитан');
 dialog();pending={blob,mime:blob.type};await save();
};
async function save(){if(exporting||!pending?.blob)return;exporting=true;const button=$('photo-save-phone');button.disabled=true;const item=pending;const closeButtons=[...$('photo-actions').querySelectorAll('[data-photo-actions-close]')];closeButtons.forEach(b=>b.disabled=true);let started=false;
 try{const mime=item.mime||item.blob.type||'image/jpeg',extension=({'image/jpeg':'jpg','image/png':'png','image/webp':'webp','image/gif':'gif','image/heic':'heic','image/heif':'heif','image/avif':'avif','image/bmp':'bmp','video/mp4':'mp4','video/webm':'webm','video/quicktime':'mov','video/x-m4v':'m4v','video/3gpp':'3gp'})[mime]||'img',name=(mime.startsWith('video/')?'video-':'photo-')+Date.now()+'.'+extension;
  if(window.AndroidFiles?.photoExportBegin){if(!AndroidFiles.photoExportBegin(name,mime))throw Error('Дождись завершения предыдущего сохранения');started=true;for(let at=0;at<item.blob.size;at+=196608){const bytes=new Uint8Array(await item.blob.slice(at,at+196608).arrayBuffer());let raw='';for(let i=0;i<bytes.length;i+=8192)raw+=String.fromCharCode(...bytes.subarray(i,i+8192));if(!AndroidFiles.photoExportChunk(btoa(raw)))throw Error('Не удалось подготовить файл');}if(!AndroidFiles.photoExportFinish())throw Error('Не удалось подготовить файл');started=false;
  }else{const url=URL.createObjectURL(item.blob),a=document.createElement('a');a.href=url;a.download=name;document.body.append(a);a.click();a.remove();setTimeout(()=>URL.revokeObjectURL(url),30000)}
  $('photo-actions').close();
 }catch(error){if(started)AndroidFiles.photoExportAbort();toast(error.message||'Не удалось сохранить фотографию')}finally{exporting=false;button.disabled=false;closeButtons.forEach(b=>b.disabled=false)}
}
function target(el){const fav=el.closest('[data-wish-open]');if(fav&&tab==='wishes'&&(state.wishes||[]).find(x=>x.id===fav.dataset.wishOpen)?.kind!=='video')return{el:fav,run:()=>favorite(fav.dataset.wishOpen)};const detail=el.closest('#wish-detail .wish-detail-image');if(detail)return{el:detail,run:()=>favorite($('wish-detail').dataset.photoId)};const image=el.closest('#album-gallery-track .album-gallery-page img');if(image)return{el:image,run:()=>window.photoHoldAction(image.closest('.album-gallery-page').dataset.mediaId)};return null}
function cancel(){if(hold)clearTimeout(hold.timer);hold=null}
document.addEventListener('pointerdown',e=>{cancel();if(!e.isPrimary||e.button!==0)return;const item=target(e.target);if(!item)return;const current={id:e.pointerId,x:e.clientX,y:e.clientY,item};current.timer=setTimeout(()=>{if(hold!==current||!item.el.isConnected)return;hold=null;suppress=item.el;suppressUntil=performance.now()+900;item.run();navigator.vibrate?.(25)},500);hold=current},{passive:true});
document.addEventListener('pointermove',e=>{if(hold&&hold.id===e.pointerId&&Math.hypot(e.clientX-hold.x,e.clientY-hold.y)>10)cancel()},{passive:true});
document.addEventListener('pointerup',cancel,{passive:true});document.addEventListener('pointercancel',cancel,{passive:true});
document.addEventListener('click',e=>{if(performance.now()<suppressUntil&&suppress?.contains(e.target)){e.preventDefault();e.stopImmediatePropagation()}},true);
document.addEventListener('contextmenu',e=>{if(target(e.target))e.preventDefault()});
})();
