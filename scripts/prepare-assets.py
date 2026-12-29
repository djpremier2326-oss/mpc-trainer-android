"""Apply the existing app patches to generated assets, leaving source files untouched."""
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
ROOT = Path(__file__).resolve().parents[1]
PATCHES = [
    'scripts/apply-rhythm-theme.py',
    'scripts/apply-custom-main-menu.py',
    'scripts/apply-theme-preview-fixes.py',
    'scripts/apply-violet-theme.py',
    'scripts/apply-violet-timeline-v3.py',
    'scripts/apply-violet-swipe-gesture-fix.py',
    'scripts/apply-violet-standard-swipe.py',
    'scripts/apply-violet-zero-default-time.py',
    'scripts/apply-violet-tools-autoscroll.py',
    'scripts/apply-violet-axis-fix.py',
    'scripts/apply-violet-timeline-sizing-fix.py',
    'scripts/apply-violet-task-icons.py',
    'scripts/apply-custom-colors.py',
    'scripts/apply-violet-walk-icon.py',
    'scripts/apply-unified-day-all-themes.py',
    'scripts/apply-notes-media-folders.py',
    'scripts/apply-notes-media-polish.py',
    'scripts/apply-wishes-video-limit.py',
    'scripts/apply-favorites-renaming.py',
    'scripts/apply-reminder-bell-fix.py',
    'scripts/remove-auto-day-switch.py',
    'scripts/separate-photos.py',
    'scripts/apply-aurora-theme.py',
    'scripts/apply-indigo-theme.py',
    'scripts/apply-plum-theme.py',
    'scripts/apply-theme-lifecycle.py',
    'scripts/apply-silver-theme.py',
]

def prepare():
    destination=ROOT / 'app/build/generated/plannerAssets'
    with tempfile.TemporaryDirectory(prefix='planner-assets-') as temporary:
        work=Path(temporary)
        assets=work / 'app/src/main/assets'
        shutil.copytree(ROOT / 'app/src/main/assets',assets)
        for patch in PATCHES:
            subprocess.run([sys.executable,str(ROOT / patch)],cwd=work,check=True)
        page=assets / 'index.html'
        html=page.read_text()
        startup='initializeExtras();\nif(!state.prefs.mainMenu.includes(tab))tab=state.prefs.mainMenu[0];'
        assert html.count(startup)==1, 'Planner startup insertion marker missing'
        # Install section renderers before the very first render, including when
        # Calendar is the first menu item. No legacy controls may reach appReady.
        html=html.replace(startup,'initializeExtras();\n</script><script src="photos-section.js"></script><script src="calendar-tools.js"></script><script src="calendar-icon-library.js"></script><script src="calendar-day-settings.js"></script><script src="more-menu.js"></script><script src="day-history.js"></script><script src="agenda.js"></script><script src="home-date-strip.js"></script><script src="calendar-photos.js"></script><script src="note-albums.js"></script><script src="section-controls.js"></script><script src="header-artworks.js"></script><script src="header-gallery.js"></script><script src="album-gallery.js"></script><script src="hidden-album.js"></script><script src="betting.js"></script><script>\ntab=state.prefs.mainMenu[0];')
        html=html.replace('</head>','<link rel="stylesheet" href="calendar-tools.css"><link rel="stylesheet" href="navigation-overlay.css"><link rel="stylesheet" href="calendar-day-settings.css"><link rel="stylesheet" href="more-menu.css"><link rel="stylesheet" href="home-date-strip.css"><link rel="stylesheet" href="calendar-photos.css"><link rel="stylesheet" href="note-albums.css"><link rel="stylesheet" href="section-controls.css"><link rel="stylesheet" href="header-gallery.css"><link rel="stylesheet" href="theme-consistency.css"><link rel="stylesheet" href="album-gallery.css"><link rel="stylesheet" href="photos-section.css"><link rel="stylesheet" href="betting.css"><script src="glass-icons.js"></script><script src="calendar-switch.js"></script><script src="betting-core.js"></script></head>')
        html=html.replace('</body>','<script src="navigation-overlay.js"></script></body>')
        html=html.replace('</body>','<script src="album-recovery.js"></script><script src="data-protection.js"></script><script src="favorites-batch.js"></script><script src="photo-export.js"></script><script src="runtime-place.js"></script><link rel="stylesheet" href="agenda.css"><link rel="stylesheet" href="glass.css"></body>')
        html=html.replace("delete state.hourlyDays[selected];","state.hourlyDays[selected]=blankHourlyRows();").replace("if(!paper)return;const today=selected===iso()", "if(!paper||paper.id==='agenda')return;const today=selected===iso()")
        photo=html.index('<div class="ice-tupac-photo">',html.index("function renderVioletTimelineDay()"))
        html=html[:photo]+html[html.index("</div>",photo)+6:]
        old_save='if(!persist()){row.time=oldTime;return}violetCloseEditor();render()'
        assert html.count(old_save)==1
        html=html.replace('oldTime=row.time;row.text=textValue;', 'before={...row},sameTime=!!row.text.trim()&&row.time===start&&violetClockMinutes(violetTaskEnd(row))===e;row.text=textValue;')
        html=html.replace('state.reminders.filter(r=>r.date===selected&&r.slot>=0&&reminderIndex(r,selected)===index).forEach(r=>r.time=start);'+old_save,
            '''const changes=state.reminders.filter(r=>r.date===selected&&r.slot>=0&&reminderIndex(r,selected)===index).map(r=>[r,r.time]);
changes.forEach(([r])=>r.time=start);
if(!persist()){rows[index]=before;changes.forEach(([r,time])=>r.time=time);error.textContent=$('save-state').textContent;error.hidden=false;return}
violetCloseEditor();window.agendaSaved(index,row,sameTime)''')
        assert 'window.agendaSaved(index,row,sameTime)' in html and 'sameTime=!!row.text.trim()' in html
        # Handle a successful palette edit once, without rebuilding the day.
        repaint="if(b.dataset.pickColor){setTimeout(()=>{if(state.prefs?.design==='ice'&&tab==='day')render()},0)}"
        close="$('color-dialog').close();if(state.prefs.design==='ice')refreshIceRows()"
        assert html.count(repaint)==1 and html.count(close)==1
        html=html.replace(repaint,'').replace(close,"$('color-dialog').close();if(state.prefs.design==='ice'&&!window.agendaPaint(colorIndex,d.pickColor))refreshIceRows()")
        # Keep the existing theme previews. Only the selection changes.
        theme="applyTheme();persist();render();renderThemeVariants();toast('Тема применена',600)"
        assert html.count(theme)==1
        html=html.replace("if(!b||b.dataset.themeVariant==='blueberry')return;", """if(!b||b.dataset.themeVariant==='blueberry'||b.getAttribute('aria-pressed')==='true')return;
const previous={variant:state.prefs.variant,colorTheme:state.prefs.colorTheme},scroll=$('agenda')?.scrollTop;""")
        html=html.replace(theme,"""try{localStorage.setItem('planner-theme-choice',b.dataset.themeVariant)}
catch{Object.assign(state.prefs,previous);toast('Не удалось сохранить тему');return}
applyTheme();render();
if(scroll!=null&&$('agenda'))$('agenda').scrollTop=scroll;
for(const item of document.querySelectorAll('#theme-variants [data-theme-variant]')){
 const active=item===b;
 item.setAttribute('aria-pressed',String(active));
 item.querySelector('span').textContent=item.querySelector('img').alt+(active?' · выбрана':'');
}
toast('Тема применена',600)""")
        # Reset the drag transform as well as the open class when closing a row.
        drag="if(el!==except)el.classList.remove('revealed')"
        assert drag in html
        html=html.replace(drag,"if(el!==except){el.classList.remove('revealed');el.querySelector('.violet-event-card').style.removeProperty('transform')}")
        html=html.replace('const old=state.prefs||{};if(FRIEND_SHIFT', '''const old=state.prefs||{};
if(window.__plannerBooting)try{
 const choice=localStorage.getItem('planner-theme-choice');
 if(['mint','glass','silver','indigo','plum','aurora'].includes(choice)){old.variant='violet';old.colorTheme=choice}
 else if(['ice','violet','graphite','rhythm'].includes(choice)){old.variant=choice;delete old.colorTheme}
}catch{}
if(FRIEND_SHIFT''')
        html=html.replace("key=menu.join('|');nav.dataset.unifiedMenu='ice'", "key=menu.join('|')+(['glass','mint','plum'].includes(state.prefs.colorTheme)?'|glass':'');nav.dataset.unifiedMenu='ice'")
        html=html.replace("${iceIcon('today')}<span>Сегодня", "${glassIcon('day')||iceIcon('today')}<span>Сегодня")
        html=html.replace("${id==='photos'?photosIcon():id==='events'?uiIcon('bell'):iceIcon(iconFor(id))}", "${glassIcon(id)||(id==='photos'?photosIcon():id==='events'?uiIcon('bell'):iceIcon(iconFor(id)))}")
        html=html.replace("${id==='plus'?referenceIcon('plus'):mainMenuIcon(id)}", "${glassIcon(id)||(id==='plus'?referenceIcon('plus'):mainMenuIcon(id))}")
        page.write_text(html)
        destination.mkdir(parents=True,exist_ok=True)
        for child in destination.iterdir():
            if child.is_dir():shutil.rmtree(child)
            else:child.unlink()
        shutil.copytree(assets,destination,dirs_exist_ok=True)
if __name__=='__main__':prepare()
