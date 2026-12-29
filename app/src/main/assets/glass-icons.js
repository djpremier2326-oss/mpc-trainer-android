// Shared by the bottom tabs, the menu sheet and its layout preview.
function glassIcon(id){
 if(!['glass','mint','plum'].includes(document.body.dataset.colorTheme))return '';
 const page='M6 4h12q3 0 3 3v11q0 3-3 3H6q-3 0-3-3V7q0-3 3-3ZM8 2v4m8-4v4M3 9h18';
 const paths={
  day:page+' M9 12h6v5H9z',
  week:page+' M7 13h10M7 17h6',
  calendar:page+' M7 13h.6m4.1 0h.6m4.1 0h.6M7 17h.6m4.1 0h.6',
  notes:'M7 2h10q3 0 3 3v14q0 3-3 3H7q-3 0-3-3V5q0-3 3-3ZM8 7h8M8 11h8M8 15h5',
  wishes:'M12 21C9 18 2 14 2 8a5.5 5.5 0 0 1 10-3A5.5 5.5 0 0 1 22 8c0 6-7 10-10 13Z',
  workout:'M1 11v2m3-8v14m3-11v8m0-4h10m0-4v8m3-11v14m3-8v2',
  calculator:'M5 2h14v20H5zM8 5h8v4H8zM8 13h1m3 0h1m3 0v5m-8 0h1m3 0h1',
  photos:'M3 4h18v16H3zM3 17l6-6 4 4 3-3 5 5M17 8a1.4 1.4 0 1 1-2.8 0A1.4 1.4 0 1 1 17 8Z',
  savings:'M3.5 6a8.5 3.5 0 1 0 17 0 8.5 3.5 0 1 0-17 0v12a8.5 3.5 0 0 0 17 0V6M3.5 12a8.5 3.5 0 0 0 17 0',
  events:'M5 10a7 7 0 0 1 14 0c0 5 2 5 2 7H3c0-2 2-2 2-7ZM10 20q2 3 4 0',
  settings:'M10 2h4l.7 2.5 2 .9 2.3-1.1 2.2 3.6-2 1.8v4.6l2 1.8-2.2 3.6-2.3-1.1-2 .9L14 22h-4l-.7-2.5-2-.9L5 19.7l-2.2-3.6 2-1.8V9.7l-2-1.8L5 4.3l2.3 1.1 2-.9ZM16 12a4 4 0 1 1-8 0 4 4 0 1 1 8 0',
  plus:'M4 6h16M4 12h16M4 18h16'
 };
 return paths[id]?'<svg class="glass-icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="'+paths[id]+'"/></svg>':'';
}
