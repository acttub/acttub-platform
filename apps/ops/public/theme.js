// 밝은 화면을 고른 사람은 그리기 전에 바꿔 둔다. 화면 머리에서 바로 돌아야 깜빡이지 않는다.
try {
  if (localStorage.getItem('ops-theme') === 'light') document.documentElement.dataset.theme = 'light'
} catch {}
