package studio.smoky

import android.graphics.Paint
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*
import kotlin.math.*

private val gutter=132.dp
private val border=Color(0xff393c40)

@Composable
fun Timeline(s:Studio, import:()->Unit, record:()->Unit) {
    Column(Modifier.fillMaxSize()) {
        Top(s,record)
        Row(Modifier.fillMaxWidth().background(Raised),verticalAlignment=Alignment.CenterVertically) {
            Row(Modifier.width(gutter),verticalAlignment=Alignment.CenterVertically) {
                Key("+",enabled=!s.recording) { s.addTrack() }
                Key(if(s.opt.snap==0) "FREE" else "1/${s.opt.snap*4}",tint=Ink) {
                    val snap = listOf(0,1,2,4,8)
                    s.options(s.opt.copy(snap=snap[(snap.indexOf(s.opt.snap)+1)%snap.size]))
                }
                Box(Modifier.weight(1f).height(40.dp).clickable { s.focus=!s.focus },contentAlignment=Alignment.Center) {
                    Caption(if(s.focus) "↙" else "↗")
                }
            }
            Ruler(s, Modifier.weight(1f).height(40.dp))
        }
        val state = rememberLazyListState()
        val n = s.p.tracks.size
        LaunchedEffect(n) { if (n>2) state.animateScrollToItem(n-1) }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),state) {
            itemsIndexed(s.p.tracks,key={_,tr->tr.id}) { i, tr ->
                Row(Modifier.fillMaxWidth().height(s.opt.rowHeight.dp)) {
                    TrackHeader(s,tr,i)
                    Box(Modifier.weight(1f).fillMaxHeight()) {
                        Lane(s,tr,i,Modifier.fillMaxSize())
                        if (i==0 && s.p.end==0L && !s.recording) {
                            Box(Modifier.align(Alignment.Center)) {
                                Key("+  "+s.t("Импорт аудио","Import audio"),true) { import() }
                            }
                        }
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(border))
            }
            item {
                Row(Modifier.fillMaxWidth().padding(8.dp),verticalAlignment=Alignment.CenterVertically) {
                    Key("+ "+s.t("Дорожка","Add track"),tint=Muted,enabled=!s.recording) { s.addTrack() }
                    if (s.p.end==0L) Key("+  MIDI",tint=Mint,enabled=!s.recording) { s.music(0) }
                }
            }
        }
        if (s.recording) Strip {
            Caption("●  REC  "+formatTime(s.stats.captured), Red, 14)
            Meter(s.stats.mic,Modifier.width(120.dp).height(8.dp))
            Key(s.t("Завершить","Finish"),true,Red) { s.stop() }
        }
        else {
            if (s.ids.isNotEmpty() || s.clipboard.isNotEmpty()) Actions(s)
            if (!s.focus) {
                Strip {
                    Key("+ "+s.t("Аудио","Audio"),tint=Mint) { import() }
                    Key(s.t("Микшер","Mixer"),tint=Ink) { s.page=Page.MIX }
                    Key("FX") { s.fx(s.track) }
                    Key("Piano Roll",tint=Ink) { s.music(0) }
                    Key(s.t("Тембры","Sounds"),tint=Ink) { s.music(1) }
                    Key(s.t("Пэды","Pads"),tint=Ink) { s.music(2) }
                    Key("Sample Lab",tint=Ink) { s.music(3) }
                    Key(s.t("Настройки","Settings"),tint=Muted) { s.page=Page.SETTINGS }
                }
            }
        }
    }
}

@Composable
private fun TrackHeader(s:Studio, tr:Track,i:Int) {
    val color=Color(tr.color)
    Column(Modifier.width(gutter).fillMaxHeight().background(if (s.selected==tr.id) Raised else Panel)
        .clickable { s.select(tr) }.padding(start=4.dp,end=3.dp),verticalArrangement=Arrangement.SpaceEvenly) {
        Row(Modifier.fillMaxWidth().height(33.dp).clickable(enabled=!s.recording) {
            s.select(tr);s.page=Page.CHANNEL
        },verticalAlignment=Alignment.CenterVertically) {
            Box(Modifier.width(4.dp).height(20.dp).background(color))
            Caption(" ${i+1}  ${tr.name}",color,13,Modifier.weight(1f))
            Caption("⋮ ",Muted,17)
        }
        Row {
            Key("M",tr.mute,Color(0xffffb251)) { s.setTrack(tr.copy(mute=!tr.mute)) }
            Key("S",tr.solo,Mint) { s.setTrack(tr.copy(solo=!tr.solo)) }
            Key("R",tr.arm,Red,!s.recording) { s.arm(tr) }
        }
        Meter(if (s.recording && tr.arm) s.stats.mic else s.stats.peaks.getOrElse(i) { 0f },
            Modifier.fillMaxWidth().height(4.dp))
        Row(Modifier.fillMaxWidth().height(28.dp),verticalAlignment=Alignment.CenterVertically) {
            Caption("%+.1f dB".format(tr.volume),Muted,11,Modifier.weight(1f).clickable { s.select(tr);s.page=Page.MIX })
            Caption(if (tr.pan==0f) "C" else (if(tr.pan<0) "L" else "R")+abs(tr.pan*100).roundToInt(),Ink,11)
            Caption("  FX  ",if(tr.fx!=Fx()) Mint else Muted,12,Modifier.clickable { s.fx(tr) })
        }
    }
}

@Composable
private fun Ruler(s:Studio,modifier:Modifier) {
    val accent=Amber
    val text=remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Ink.toArgb() } }
    val density = LocalDensity.current.density
    BoxWithConstraints(modifier) {
        val widthPx=constraints.maxWidth
        LaunchedEffect(s.time,s.zoom,widthPx) {
            val span = (widthPx*RATE/(s.zoom*density)).toLong()
            if (s.playing && (s.time < s.left || s.time > s.left+span)) s.left=(s.time-span/8).coerceAtLeast(0)
        }
        Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures(onTap = { s.seek(s.quantize(s.left+(it.x*RATE/(s.zoom*density)).toLong())) },
                onLongPress={ at ->
                    val frame=s.quantize(s.left+(at.x*RATE/(s.zoom*density)).toLong())
                    s.change(s.p.copy(markers=if(frame in s.p.markers) s.p.markers-frame else (s.p.markers+frame).sorted()))
                })
        }) {
            val px=s.zoom*density/RATE
            grid(s,px,true,text)
            for (marker in s.p.markers) {
                val x=(marker-s.left)*px
                drawLine(Mint,Offset(x,0f),Offset(x,size.height),2.dp.toPx())
                drawRect(Mint,Offset(x,0f),Size(9.dp.toPx(),6.dp.toPx()))
            }
            val x=(s.time-s.left)*px
            drawPath(Path().apply {
                moveTo(x-6.dp.toPx(),0f);lineTo(x+6.dp.toPx(),0f)
                lineTo(x+6.dp.toPx(),size.height-8.dp.toPx());lineTo(x,size.height)
                lineTo(x-6.dp.toPx(),size.height-8.dp.toPx());close()
            },accent)
        }
    }
}

private fun DrawScope.grid(s:Studio,px:Float, ruler:Boolean=false,text:Paint?=null) {
    val beat=60.0*RATE/s.p.bpm
    val bar=beat*s.p.beats
    var spacing=bar
    while (spacing*px<35.dp.toPx()) spacing*=2
    val div=if (spacing==bar && beat*px>12.dp.toPx()) s.p.beats else 1
    val first=floor(s.left/spacing).toLong()
    var i=first
    while (i*spacing<=s.left+size.width/px) {
        val x=((i*spacing-s.left)*px).toFloat()
        for (k in 0 until div) {
            val a=x+(k*spacing*px/div).toFloat()
            val color = if (k==0) { if (ruler) Muted else border } else Color(0xff2e3135)
            drawLine(color,Offset(a,if (ruler) size.height*.68f else 0f),Offset(a,size.height),1.dp.toPx())
        }
        if (text!=null) {
            text.textSize=11.sp.toPx()
            canvasText((1+(i*spacing/bar).roundToLong()).toString(),x+4.dp.toPx(),17.dp.toPx(),text)
        }
        i++
    }
    if (s.end>s.start) {
        drawRect(Mint.copy(alpha=if (ruler) .24f else .07f),Offset((s.start-s.left)*px,0f),
            Size((s.end-s.start)*px,size.height))
    }
}
private fun DrawScope.canvasText(label:String,x:Float,y:Float,paint:Paint) {
    drawContext.canvas.nativeCanvas.drawText(label,x,y,paint)
}

internal fun dragClips(project: Project, ids:Set<String>, delta: Long, rowDelta:Int):Project {
    val picked = project.tracks.flatMapIndexed { i,tr -> tr.clips.filter { it.id in ids }.map { i to it } }
    if (picked.isEmpty()) return project
    val shift = max(delta,-picked.minOf { it.second.start })
    val rows = rowDelta.coerceIn(-picked.minOf { it.first },project.tracks.lastIndex-picked.maxOf { it.first })
    return project.copy(tracks=project.tracks.mapIndexed { i,tr ->
        tr.copy(clips=tr.clips.filterNot { it.id in ids } +
            picked.filter { it.first+rows==i }.map { (_,c)->c.copy(start=c.start+shift) })
    })
}

@Composable
fun Lane(s:Studio,tr:Track,index:Int,modifier:Modifier,editor:Boolean=false) {
    val accent=Amber
    val waves=remember(s.folder) { mutableStateMapOf<String,FloatArray>() }
    val keys=tr.clips.map { it.source }.toSet()
    LaunchedEffect(keys) {
        waves.keys.toList().filterNot { it in keys }.forEach { waves.remove(it) }
        for (id in keys) if (id !in waves) {
            val folder=s.folder
            val peaks=withContext(Dispatchers.IO) { runCatching { Peaks.read(folder,id) }.getOrNull() }
            if(peaks!=null) waves[id]=peaks
        }
    }
    val paint=remember { Paint(Paint.ANTI_ALIAS_FLAG).apply { color=Base.toArgb(); isFakeBoldText=true } }
    Canvas(modifier.clipToBounds().background(if(s.selected==tr.id) Color(0xff1e2125) else Color(0xff1a1c1e))
        .pointerInput(tr.id) {
            awaitEachGesture {
                val down=awaitFirstDown(requireUnconsumed=false)
                val before=s.p
                val lane=before.tracks.firstOrNull { it.id==tr.id } ?: return@awaitEachGesture
                val px=s.zoom*density/RATE
                val initial=s.left
                val at=initial+(down.position.x/px).toLong()
                val hit=lane.clips.lastOrNull { at>=it.start && at<it.end }
                val manual = hit!=null && hit.id in s.ids
                val handle=if (manual) min(17.dp.toPx(),hit!!.length*px/3) else 0f
                val leftEdge=hit!=null && (at-hit.start)*px<handle
                val rightEdge=hit!=null && (hit.end-at)*px<handle
                var moved=false
                var pinch=false
                var edited=false
                var cancelled=false
                var row=0
                var lastTime=down.uptimeMillis
                do {
                    val event=awaitPointerEvent()
                    if (event.changes.any { it.isConsumed }) { cancelled=true;break }
                    val change=event.changes.first()
                    val offset=change.position-down.position
                    lastTime=change.uptimeMillis
                    if (event.changes.count { it.pressed }>=2) {
                        pinch=true
                        val pivot=event.calculateCentroid(useCurrent=false).x
                        if (pivot.isFinite()) {
                            val center=s.left+pivot*RATE/(s.zoom*density)
                            s.zoom=(s.zoom*event.calculateZoom()).coerceIn(2f,10000f)
                            s.left=(center-(pivot+event.calculatePan().x)*RATE/(s.zoom*density)).toLong().coerceAtLeast(0)
                        }
                        event.changes.forEach { it.consume() }
                    } else if (!pinch && (moved || offset.getDistance()>viewConfiguration.touchSlop)) {
                        if (!moved && !manual && abs(offset.y)>abs(offset.x) && !editor) { cancelled=true;break }
                        moved=true
                        change.consume()
                        if (hit!=null && manual && !s.recording) {
                            val amount=(offset.x/px).roundToLong()
                            val next=when {
                                leftEdge -> before.editClip(hit.id) { it.trim(s.quantize(it.start+amount).coerceAtMost(it.end-1),it.end) }
                                rightEdge -> before.editClip(hit.id) { it.trim(it.start,s.quantize(it.end+amount).coerceAtLeast(it.start+1)) }
                                else -> {
                                    row=if(editor) 0 else (offset.y/size.height).roundToInt()
                                    dragClips(before,s.ids,s.quantize(hit.start+amount)-hit.start,row)
                                }
                            }
                            s.change(next,false);edited=true
                        } else s.left=(initial-(offset.x/px).toLong()).coerceAtLeast(0)
                    }
                } while (event.changes.any { it.pressed })
                if (edited) {
                    s.change(if (cancelled || pinch) before else s.p)
                    if (!cancelled && !pinch && row!=0) s.selected=s.p.tracks.find { it.clips.any { c->c.id==hit?.id } }?.id ?: tr.id
                } else if (!cancelled && !moved && !pinch) {
                    if (lastTime-down.uptimeMillis>=viewConfiguration.longPressTimeoutMillis && hit!=null) {
                        s.multiple=false;s.select(lane,hit);s.page=Page.EDITOR
                    } else {
                        if(!editor || hit!=null) s.select(lane,hit)
                        s.seek(s.quantize(at))
                    }
                }
            }
        }) {
        val px=s.zoom*density/RATE
        grid(s,px)
        for(c in tr.clips) {
            val x=(c.start-s.left)*px
            val w=c.length*px
            if (x+w<0 || x>size.width) continue
            val selected=c.id in s.ids
            val color=Color(tr.color)
            val top=4.dp.toPx()
            val h=size.height-2*top
            val header=20.dp.toPx()
            val rect=Size(w,h)
            drawRoundRect(color.copy(alpha=if(selected) .36f else .20f),Offset(x,top),rect,CornerRadius(4.dp.toPx()))
            clipRect(max(0f,x),top,min(size.width,x+w),top+h) {
                drawRect(color,Offset(x,top),Size(w,header))
                paint.textSize=11.sp.toPx()
                canvasText((if(c.midi!=null) "MIDI  " else if (c.group!=null) "◆  " else "")+c.name,max(0f,x)+6.dp.toPx(),top+14.dp.toPx(),paint)
                waves[c.source]?.let { samples ->
                    val base=top+header+(h-header)/2
                    val stride=max(1f,1.dp.toPx())
                    var k=max(0f,x)
                    val scale=linear(c.gain)
                    while(k<min(size.width,x+w)) {
                        val frame=((k-x)/px).toLong().coerceIn(0L,c.length-1)
                        val span=max(1L,(stride/px).toLong())
                        val off=c.offset+if(c.reverse) max(0,c.length-frame-span) else frame
                        val begin=(off/PEAK_FRAMES).toInt()
                        val last=min(samples.lastIndex,((off+span-1)/PEAK_FRAMES).toInt())
                        var peak=0f
                        for (j in begin..last) peak=max(peak,samples[j])
                        val amp=min(1f,peak*scale)*(h-header)*.46f
                        drawLine(color,Offset(k,base-amp),Offset(k,base+amp),stride)
                        k+=stride
                    }
                }
                if (c.fadeIn>0) drawLine(Ink,Offset(x,top+h),Offset(x+c.fadeIn*px,top+header),2.dp.toPx())
                if (c.fadeOut>0) drawLine(Ink,Offset(x+w,top+h),Offset(x+w-c.fadeOut*px,top+header),2.dp.toPx())
            }
            drawRoundRect(if (selected) Ink else color,Offset(x,top),rect,CornerRadius(4.dp.toPx()),
                style=Stroke(if (selected) 2.dp.toPx() else 1f))
            if (selected) for(edge in listOf(x,x+w-5.dp.toPx())) {
                drawRoundRect(Ink,Offset(edge,size.height*.36f),Size(5.dp.toPx(),size.height*.32f),CornerRadius(2.dp.toPx()))
            }
        }
        var previous: Offset?=null
        for (node in tr.automation) {
            val point=Offset((node.frame-s.left)*px,size.height*(12-node.db)/48)
            previous?.let { drawLine(accent,it,point,2.dp.toPx()) }
            drawCircle(accent,4.dp.toPx(),point)
            previous=point
        }
        fun curve(nodes:List<Keyframe>,tint:Color,scale:Float,offset:Float) {
            var last:Offset?=null
            for (node in nodes) {
                val point=Offset((node.frame-s.left)*px,size.height*(offset-node.value*scale))
                last?.let { drawLine(tint,it,point,1.5.dp.toPx()) }
                drawCircle(tint,3.dp.toPx(),point)
                last=point
            }
        }
        curve(tr.panCurve,Color(0xff9cbbff),.45f,.5f)
        curve(tr.wetCurve,Mint,.9f,.95f)
        if (tr.arm && s.recording) {
            val wave=s.stats.wave
            for (k in wave.indices) {
                val x=(s.time-s.left-(wave.size-k)*RATE/40)*px
                val amp=wave[k]*size.height*.45f
                drawLine(Red,Offset(x,size.height/2-amp),Offset(x,size.height/2+amp),max(2f,RATE*px/40))
            }
        }
        val x=(s.time-s.left)*px
        drawLine(if(s.recording) Red else accent,Offset(x,0f),Offset(x,size.height),1.5.dp.toPx())
    }
}
