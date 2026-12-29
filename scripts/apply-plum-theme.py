"""Register the muted plum palette without changing stored variant values."""
from pathlib import Path
p=Path('app/src/main/assets/index.html');s=p.read_text()
def replace(old,new):
 global s
 assert old in s,'Plum registration marker missing: '+old[:80]
 s=s.replace(old,new,1)
replace("bg=appearance?.colorTheme==='indigo'", "bg=appearance?.colorTheme==='plum'&&variant==='violet'?'#f8f9f3':appearance?.colorTheme==='indigo'")
replace("const indigo=p.variant==='violet'", "const plum=p.variant==='violet'&&p.colorTheme==='plum',indigo=p.variant==='violet'")
replace("t=indigo?", "t=plum?['Олива','#f8f9f3','#f7f4f3','#22261a','#626852','#d6dcc6','#586e26',false]:indigo?")
replace("l=indigo?", "l=plum?['#586e26','#f7f4f3','#fffdfb','#22261a','#d6dcc6','#eee8eb','#d6dcc6']:indigo?")
replace("document.body.dataset.colorTheme=indigo?", "document.body.dataset.colorTheme=plum?'plum':indigo?")
replace("$('theme-current').textContent=indigo?", "$('theme-current').textContent=plum?'Олива':indigo?")
replace("['indigo','Индиго']].map", "['indigo','Индиго'],['plum','Олива']].map")
s=s.replace("['aurora','indigo']", "['aurora','indigo','plum']")
replace("['ice','rhythm','violet','aurora','indigo'].includes(id)", "['ice','rhythm','violet','aurora','indigo','plum'].includes(id)")
p.write_text(s)
