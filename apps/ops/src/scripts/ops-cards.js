// 접는 카드(OpsCard·OpsFold)의 접힘과 광고 표의 정렬을 기억한다. 새 스냅샷이 오면 화면을 다시 그리므로, 기억하지 않으면 몇 분마다
// 도로 펴지고 최신순으로 돌아간다. 카드가 펴졌다 접히지 않게 모듈이 아니라 카드 바로 뒤에서 도는 파일로 둔다.
{
  // 시크릿 창 등에서 저장이 막혀도 접기와 정렬 자체는 된다.
  const load = (name) => { try { return localStorage.getItem(name) } catch { return null } }
  const save = (name, value) => { try { localStorage.setItem(name, value) } catch {} }

  let folds = {}
  try { folds = { ...JSON.parse(load('ops-folds')) } } catch {} // 저장된 게 깨졌으면 모두 편 채로 시작한다.
  for (const fold of document.querySelectorAll('details[data-fold]')) {
    // 저장 이름은 '박스|카드 제목' 또는 '카드 제목|소제목'. 제목을 바꾸면 접어 둔 것이 한 번 펴진다.
    const name = `${fold.parentElement.closest('details[data-fold]')?.dataset.fold ?? '박스'}|${fold.dataset.fold}`
    if (typeof folds[name] === 'boolean') fold.open = folds[name]
    fold.addEventListener('toggle', () => {
      folds[name] = fold.open
      save('ops-folds', JSON.stringify(folds))
    })
  }

  const sorts = document.querySelector('[data-ads-sort]')
  const body = document.querySelector('[data-ads-table] tbody')
  if (sorts && body) {
    // 광고 줄은 바로 뒤 상세 줄과 함께 옮긴다. 펼쳐 둔 상세도 그대로 남는다.
    const ads = [...body.querySelectorAll('[data-ad-row]')].map((row) => [row, row.nextElementSibling])
    const sort = (by) => {
      // 만든 날은 글자, 나머지는 숫자로 견준다. 값이 없으면 맨 아래로 보낸다(0 은 값이다).
      const value = ([{ dataset }]) => (by === 'created' ? dataset.created ?? '' : Number(dataset[by] || -Infinity))
      body.append(...[...ads].sort((a, b) => (value(a) < value(b) ? 1 : value(a) > value(b) ? -1 : 0)).flat())
      for (const button of sorts.children) button.ariaPressed = button.dataset.sort === by
    }
    const saved = load('ops-ads-sort')
    if ([...sorts.children].some((button) => button.dataset.sort === saved)) sort(saved)
    sorts.addEventListener('click', ({ target }) => {
      if (!target.dataset.sort) return
      sort(target.dataset.sort)
      save('ops-ads-sort', target.dataset.sort)
    })
    body.addEventListener('click', ({ target }) => {
      if (!target.matches('.ad-detail-toggle')) return
      const detail = target.closest('tr').nextElementSibling
      detail.hidden = !detail.hidden
      target.ariaExpanded = !detail.hidden
    })
  }
}
