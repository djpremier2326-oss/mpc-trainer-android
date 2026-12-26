'use strict';
// Each row: movement, form cue, beginner, intermediate, progression, final set count.
// Timed steps use a single hold at all three levels.
const WADE={
 wadePush:['Отжимания',[
 ['От стены','Корпус прямой. Подведи грудь к стене и плавно оттолкнись.',10,25,50,3],
 ['От высокой опоры','Упрись в устойчивую опору на уровне пояса. Опускай грудь к краю.',10,20,40,3],
 ['С колен','Держи прямую линию от коленей до плеч.',10,15,30,3],
 ['Неполные отжимания','Из упора на носках опустись до середины амплитуды.',8,12,25,2],
 ['Полные отжимания','Опусти грудь почти до пола, затем выпрями руки без рывка.',5,10,20,2],
 ['Узкие отжимания','Сблизь ладони под грудью. Держи локти ближе к корпусу.',5,10,20,2],
 ['Разновысокие отжимания','Одна рука на устойчивом мяче, другая на полу. Поменяй стороны.',5,10,20,2],
 ['Неполные на одной руке','Разведи стопы для равновесия и работай в верхней половине движения.',5,10,20,2],
 ['Рычажные отжимания','Вытяни вспомогательную руку в сторону на мяче. Основную руку сгибай под грудью.',5,10,20,2],
 ['На одной руке','Свободная рука за спиной. Сохраняй ровное положение таза и плеч.',5,10,100,1]]],
 wadeSquat:['Приседания',[
 ['В стойке на плечах','Поддерживай таз ладонями. Сгибай ноги, направляя колени ко лбу. Не переноси вес на шею.',10,25,50,3],
 ['Складные приседания','Наклонись вперёд и опирайся прямыми руками на низкую устойчивую опору.',10,20,40,3],
 ['С поддержкой','Держись за опору на уровне пояса, помогая себе руками при подъёме.',10,15,30,3],
 ['Полуприседания','Присядь до параллели бёдер с полом. Пятки остаются на полу.',8,35,50,2],
 ['Полные приседания','Опустись до комфортной глубины, колени направь вдоль носков.',5,10,30,2],
 ['Сомкнутые приседания','Соедини стопы, вытяни руки вперёд и опускайся без отрыва пяток.',5,10,20,2],
 ['Разновысокие приседания','Положи пятку вытянутой ноги на устойчивый мяч. Приседай на опорной ноге.',5,10,20,2],
 ['Полуприседания на одной ноге','Вытяни свободную ногу вперёд. Опусти бедро до параллели полу.',5,10,20,2],
 ['На одной ноге с помощью','На выходе из нижнего положения помогай рукой, опираясь на мяч сбоку.',5,10,20,2],
 ['На одной ноге','Свободная нога вытянута вперёд. Поднимайся без раскачивания.',5,10,50,2]]],
 wadePull:['Подтягивания',[
 ['Вертикальная тяга','Возьмись за крепкую вертикальную опору, отклонись назад и подтяни грудь к рукам.',10,20,40,3],
 ['Горизонтальная тяга','Под низкой перекладиной тяни прямой корпус вверх, опираясь на пятки.',10,20,30,3],
 ['Подтягивания складным ножом','Поставь пятки на опору перед собой и помогай ногами в нижней части движения.',10,15,20,3],
 ['Неполные подтягивания','Начинай с согнутых под прямым углом рук. Подними подбородок выше перекладины.',8,11,15,2],
 ['Полные подтягивания','Из активного виса подтянись без маха и плавно опустись.',5,8,10,2],
 ['Узкие подтягивания','Сблизь кисти на перекладине и подтягивайся без рывков.',5,8,10,2],
 ['Разнохватные с захватом запястья','Одной рукой держи перекладину, другой обхвати запястье рабочей руки.',5,7,9,2],
 ['Неполные на одной руке','Начни с угла в локте около 90°. Выполняй верхнюю половину движения.',4,6,8,2],
 ['На одной руке с помощью','Второй рукой держи полотенце на перекладине. Помогай на старте.',3,5,7,2],
 ['На одной руке','Из активного виса на одной руке плавно поднимись и вернись без падения.',1,3,6,2]]],
 wadeLegs:['Подъёмы ног',[
 ['Подтягивание коленей сидя','Сидя на краю скамьи, подтяни колени к груди и снова вытяни ноги.',10,25,40,3],
 ['Подъём коленей лёжа','Сохраняй прямой угол в коленях. Подними бёдра до вертикали.',10,20,35,3],
 ['Подъём согнутых ног лёжа','Слегка согни ноги и сохраняй этот угол во время подъёма.',10,15,30,3],
 ['Лягушка лёжа','Подтяни колени, выпрями ноги вверху и медленно опусти прямыми.',8,15,25,3],
 ['Подъём прямых ног лёжа','Не прогибай поясницу. Подними прямые ноги вверх и опусти над полом.',5,10,20,2],
 ['Подъём коленей в висе','Без раскачивания подними согнутые колени до уровня таза.',5,10,15,2],
 ['Подъём согнутых ног в висе','Сохраняй колени слегка согнутыми и подними стопы до уровня таза.',5,10,15,2],
 ['Лягушка в висе','Подними колени, выпрями ноги горизонтально и опусти прямыми.',5,10,15,2],
 ['Частичный подъём прямых ног в висе','Работай между наклоном 45° и горизонталью, не раскачиваясь.',5,10,15,2],
 ['Подъём прямых ног в висе','Подними прямые ноги из виса до горизонтали и подконтрольно опусти.',5,10,30,2]]],
 wadeBridge:['Мосты',[
 ['Короткий мост','Лёжа на спине, согни ноги и подними таз до линии плеч и коленей.',10,25,50,3],
 ['Прямой мост','Из положения сидя подними таз на прямых руках и пятках.',10,20,40,3],
 ['Наклонный мост','Руки на устойчивой приподнятой опоре за спиной. Плавно подними таз.',8,15,30,3],
 ['Мост с касанием головой','Из моста согни руки до лёгкого касания мягкой опоры головой. Вес удерживай руками.',8,15,25,2],
 ['Полумост','Из полного моста опусти поясницу до высокой мягкой опоры и вернись.',8,15,20,2],
 ['Полный мост','Ладони рядом с ушами. Поднимись на руки и стопы, плавно опустись.',6,10,15,2],
 ['Спуск по стене','Стоя спиной к стене, постепенно переставляй руки вниз до положения моста.',3,6,10,2],
 ['Подъём по стене','Из моста у стены поднимайся, переставляя руки вверх по стене.',2,4,8,2],
 ['Опускание в мост из стойки','Из положения стоя плавно перейди в мост со страховкой. Вернись удобным способом.',1,3,6,2],
 ['Мост из стойки и обратно','Выполни спуск и возврат в стойку без стены, со страховкой.',1,3,30,2]]],
 wadeStand:['Отжимания в стойке на руках',[
 ['Стойка на голове у стены','С опорой на предплечья или ладони разгружай шею. Осваивай только со страховкой.',30,60,120,1],
 ['Стойка ворона','Упрись коленями в плечи над локтями. Плавно перенеси вес на ладони.',10,30,60,1],
 ['Стойка на руках у стены','На прямых руках удерживай корпус вытянутым, пятки у стены.',30,60,120,1],
 ['Неполные отжимания в стойке','У стены сгибай руки до половины амплитуды и выпрямляй.',5,10,20,2],
 ['Полные отжимания в стойке','Медленно опусти голову к мягкой опоре и выжми себя вверх, не нагружая шею.',5,10,15,2],
 ['Узкие отжимания в стойке','Постепенно сближай ладони. Контролируй локти и баланс.',5,9,12,2],
 ['Разновысокие в стойке','Одна ладонь на устойчивом возвышении. Меняй рабочую сторону.',5,8,10,2],
 ['Неполные в стойке на одной руке','Выполняй только верхнюю часть амплитуды с опорой ног о стену.',4,6,8,2],
 ['Рычажные в стойке','Вспомогательную руку вытяни в сторону на опоре, сгибай рабочую руку.',3,4,6,2],
 ['В стойке на одной руке','Контролируй спуск и подъём на одной руке. Обязательна надёжная страховка.',1,2,5,1]]]
};
const wadeKeys=Object.keys(WADE);
const wadeLevels=['Начальный','Средний','Переход'];
let wadeOpen=false,holdUntil=0;
function wadeTimed(k,i){return k==='wadeStand'&&i<3}
function wadeSides(k,i){return i>=6&&['wadePull','wadePush','wadeSquat','wadeStand'].includes(k)}
function wadeTarget(k,i,level){
 const row=WADE[k][1][i],timed=wadeTimed(k,i);
 const sets=timed?1:level===2?row[5]:level+1;
 const count=row[2+level];
 return {sets,count,label:timed?count+' с':sets+' × '+count};
}
function wadeReps(k,e){
 const goal=wadeTarget(k,e.stage,e.level||0);
 return Array(goal.sets*(wadeSides(k,e.stage)?2:1)).fill(goal.count);
}
function wadeLabel(i,level){return i===9&&level===2?'Мастер':wadeLevels[level]}
function wadeCard(k,w){
 const e=w.exercises[k],i=e.stage,plan=WADE[k],s=w.session?.exercise===k?w.session:null;
 const last=w.history.find(h=>h.exercise===k);
 return `<button class="workout-card" data-workout-open="${k}">
 <div class="workout-card-top"><strong>${plan[0]}</strong><span>${i+1} / 10 ›</span></div>
 <div class="wd-track">${plan[1].map((_,n)=>'<i class="'+(n<=i?'lit':'')+'"></i>').join('')}</div>
 <div>${plan[1][i][0]}</div><small>${s?'Продолжить · '+s.done.filter(Boolean).length+' из '+s.done.length:wadeTarget(k,i,e.level||0).label+(wadeSides(k,i)?' на сторону':'')+(last?' · '+new Date(last.at).toLocaleDateString('ru-RU'):'')}</small></button>`;
}
const wadeWeeks=[
 ['Новая кровь',[[1,0,3],[5,2,1]]],
 ['Хорошее поведение',[[1,0,3],[3,2,1],[5,4,5]]],
 ['Ветеран',[[1,2],[2,0],[3,3],[4,4],[5,1],[6,5]]]
];
function wadeHome(w){
 const routine=w.wadeWeek||0,day=new Date().getDay(),week=wadeWeeks[routine][1];
 return `<section class="workout-page wd">
 <button class="btn" data-wade-home="exit">‹ Все тренировки</button>
 <h2>Пол Уэйд</h2><p>Большая шестёрка · 10 ступеней в каждой серии</p>
 ${workoutTimerMarkup()}
 <div class="workout-card wd-schedule"><label>Программа на неделю
 <select id="wd-week">${wadeWeeks.map(([n],i)=>'<option value="'+i+'" '+(i===routine?'selected':'')+'>'+n+'</option>').join('')}</select></label>
 ${week.map(([d,...keys])=>'<div class="wd-day"><b>'+['Вс','Пн','Вт','Ср','Чт','Пт','Сб'][d]+(day===d?' · сегодня':'')+'</b>'+keys.map(j=>'<button data-wade-day="'+wadeKeys[j]+'">'+WADE[wadeKeys[j]][0]+' ›</button>').join('')+'</div>').join('')}
 <small>${week.some(([d])=>d===day)?'Остальные дни — отдых.':'Сегодня по плану отдых.'} Перед работой разомнись. Подходы для разминки в норматив не входят.</small></div>
 <p>Начни с простых движений. К мостам и стойкам переходи после освоения полных отжиманий, приседаний, подтягиваний и подъёмов прямых ног лёжа. Для перевёрнутых поз нужна страховка.</p>
 <div class="workout-list">${wadeKeys.map(k=>wadeCard(k,w)).join('')}</div></section>`;
}
function wadeDetail(k,w){
 const e=w.exercises[k],i=e.stage,level=e.level||0,plan=WADE[k],row=plan[1][i];
 const s=w.session?.exercise===k?w.session:null,legacy=s&&s.wadeLevel===undefined;
 const reps=s?s.reps:wadeReps(k,e),sides=!legacy&&wadeSides(k,i),timed=wadeTimed(k,i);
 const latest=w.history.find(h=>h.exercise===k&&h.stage===i&&h.wadeLevel===level);
 const goal=wadeTarget(k,i,level);
 const met=latest&&latest.done.every(Boolean)&&latest.reps.length===wadeReps(k,e).length&&latest.reps.every(n=>n>=goal.count);
 const locked=s?'disabled':'';
 return `<section class="workout-page wd">
 <button class="btn" data-workout-back>‹ Пол Уэйд</button>
 <h2>${plan[0]}</h2>
 <div class="workout-card">
 <label>Ступень ${i+1} из 10<select id="wd-stage" ${locked}>${plan[1].map(([n],j)=>'<option '+(j===i?'selected':'')+' value="'+j+'">'+(j+1)+'. '+n+'</option>').join('')}</select></label>
 <p>${row[1]}</p>
 <div class="wd-goals">${wadeLevels.map((_,l)=>`<button data-wade-level="${l}" aria-pressed="${level===l}" ${locked}>${wadeLabel(i,l)}<strong>${wadeTarget(k,i,l).label}</strong></button>`).join('')}</div>
 <small>${legacy?'Заверши начатую тренировку по старому плану.':timed?'Удержание в секундах.':'Подходы × повторения'+(sides?' на каждую сторону.':'.')} Увеличивай нагрузку только при уверенной технике.</small>
 ${met&&!s?`<p>Норматив выполнен. ${level<2?'Когда будешь готов, выбери следующий уровень.':i===9?'Достигнут уровень мастера.':'Если движение даётся уверенно, можно перейти дальше.'}</p>${level<2||i<9?'<button class="btn" data-wade-next>Перейти · '+(level<2?wadeLabel(i,level+1):plan[1][i+1][0])+' ›</button>':''}`:''}
 </div>
 <h3>Мои подходы</h3>
 ${timed?'<button class="btn" id="wd-hold">Таймер удержания · '+goal.count+' с</button>':''}
 <div class="workout-card">${reps.map((n,j)=>`<div class="wd-set"><label for="wd-n${j}">${sides?(j%2?'Правая':'Левая')+' · '+(Math.floor(j/2)+1):'Подход '+(j+1)}</label><input id="wd-n${j}" aria-label="Фактически выполнено, ${timed?'секунд':'повторений'}" type="number" min="1" max="999" inputmode="numeric" value="${n}" ${s?.done[j]?'disabled':''}><button data-workout-set="${j}" aria-pressed="${!!s?.done[j]}">${s?.done[j]?'✓ Снять':'Готово'}</button></div>`).join('')}
 <small>Укажи результат и нажми «Готово». Чтобы исправить, сними отметку.</small></div>
 <button class="btn primary workout-finish" data-workout-finish ${s?.done.some(Boolean)?'':'disabled'}>Завершить упражнение</button>
 ${workoutRestMarkup(k)}
 <label>Отдых, секунд<input id="wd-rest" type="number" min="10" max="900" value="${e.rest}"></label>
 <h3>Последние результаты</h3>
 ${w.history.filter(h=>h.exercise===k).slice(0,5).map(h=>'<p>'+new Date(h.at).toLocaleDateString('ru-RU')+' · '+plan[1][h.stage][0]+'<br>'+wadeRecord(h)+'</p>').join('')||'<p>Здесь появятся завершённые подходы.</p>'}
 </section>`;
}
function wadeRecord(h){
 const both=h.wadeLevel!==undefined&&wadeSides(h.exercise,h.stage);
 return (h.wadeLevel===undefined?'Прежний план':wadeLabel(h.stage,h.wadeLevel))+' · '+h.reps.map((n,j)=>(both?(j%2?'П ':'Л '):'')+(h.done[j]?n:'—')).join(' / ')+(wadeTimed(h.exercise,h.stage)?' с':' повт.');
}
function changeWade(stage,level){
 const k=workoutActive;
 if(!WADE[k]||workoutEnsure().session?.exercise===k)return;
 if(workoutSave(w=>Object.assign(w.exercises[k],{stage,level}))){
  holdUntil=0;renderWorkout();$('view').scrollTop=0;
 }
}
document.addEventListener('change',ev=>{
 const el=ev.target;
 if(el.id==='wd-week'&&workoutSave(w=>w.wadeWeek=Number(el.value)))renderWorkout();
 if(el.id==='wd-stage')changeWade(Number(el.value),0);
 if(el.id==='wd-rest'){
  const e=workoutEnsure().exercises[workoutActive];
  if(!el.value||!el.checkValidity()){el.value=e.rest;toast('Отдых от 10 до 900 секунд');return}
  if(workoutSave(()=>e.rest=Number(el.value))){const label=document.querySelector('.workout-rest-circle:not(.running) strong');if(label)label.textContent=e.rest+' сек.'}
 }
});
function updateHold(){
 const b=document.getElementById('wd-hold');
 if(!holdUntil)return;
 if(!b){holdUntil=0;return}
 const left=Math.ceil((holdUntil-Date.now())/1000);
 b.textContent=left>0?'Остановить · '+left+' с':'Время вышло · повторить';
 if(left<=0){holdUntil=0;navigator.vibrate?.([200,100,200])}
}
document.addEventListener('click',ev=>{
 const b=ev.target.closest('button');
 if(!b||tab!=='workout')return;
 const d=b.dataset;
 if(d.wadeDay){workoutActive=d.wadeDay;renderWorkout();$('view').scrollTop=0;return}
 if(d.wadeHome){wadeOpen=d.wadeHome==='enter';workoutActive=null;renderWorkout();$('view').scrollTop=0;return}
 const k=workoutActive;
 if(!WADE[k])return;
 const e=workoutEnsure().exercises[k],l=e.level||0;
 if(d.wadeLevel!==undefined)changeWade(e.stage,Number(d.wadeLevel));
 if(d.wadeNext!==undefined)changeWade(e.stage+(l===2?1:0),(l+1)%3);
 if(b.id==='wd-hold'){
  if(holdUntil){holdUntil=0;b.textContent='Начать удержание'}
  else{holdUntil=Date.now()+1000*wadeTarget(k,e.stage,l).count;updateHold()}
 }
});
