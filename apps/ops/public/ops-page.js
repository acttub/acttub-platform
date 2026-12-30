// 운영 화면(OpsPage.astro)의 접기와 광고 표 정렬. 보안 헤더(CSP)가 화면에 적힌 스크립트를 막아 파일로 둔다.

// 카드와 카드 안 소제목을 접이식으로 바꾸고 접어 둔 것을 기억한다. 새 스냅샷이 오면 페이지를 통째로 다시
// 그리므로, 기억하지 않으면 접어 둔 게 몇 분마다 도로 펴진다.
;(() => {
  const KEY = 'ops-folds'
  let state = {}
  try {
    const saved = JSON.parse(localStorage.getItem(KEY) || '{}')
    if (saved && typeof saved === 'object') state = saved
  } catch {
    // 저장된 게 깨졌으면 기본 상태로 시작한다 — 화면을 못 그리는 것보다 낫다.
  }
  const save = () => {
    try {
      localStorage.setItem(KEY, JSON.stringify(state))
    } catch {
      // 시크릿 창 등에서 저장이 막힌다. 접는 것 자체는 그대로 된다.
    }
  }

  // 카드 이름은 제목의 첫 텍스트만 쓴다 — 뒤에 붙은 링크·배지까지 넣으면
  // 링크 문구가 바뀔 때 열쇠가 달라져 접어 둔 게 풀린다.
  const cardName = (card) => {
    const head = card.querySelector('h3')
    if (!head) return ''
    const first = [...head.childNodes].find(
      (node) => node.nodeType === 3 && node.textContent.trim()
    )
    return (first ? first.textContent : head.textContent).trim().slice(0, 30)
  }

  // 열쇠가 겹치면 두 자리가 서로의 접힘 상태를 덮어쓴다. 마크업으로 이미
  // 붙어 있는 것부터 담아 두고, 겹치면 번호를 붙인다.
  const used = new Set(
    [...document.querySelectorAll('[data-fold]')].map((node) => node.dataset.fold)
  )
  const uniqueKey = (base) => {
    let key = base
    for (let n = 2; used.has(key); n++) key = base + '#' + n
    used.add(key)
    return key
  }

  // 카드(박스)를 통째로 접는다 — 제목 줄이 손잡이다.
  document.querySelectorAll('.ops-card').forEach((card) => {
    const head = card.querySelector(':scope > h3')
    if (!head) return
    const rest = [...card.childNodes].filter((node) => node !== head)

    const fold = document.createElement('details')
    fold.className = 'card-body'
    fold.dataset.fold = uniqueKey('박스|' + cardName(card))
    fold.open = true
    const summary = document.createElement('summary')
    const mark = document.createElement('span')
    mark.className = 'fold-mark'
    mark.setAttribute('aria-hidden', 'true')
    summary.append(mark, head)
    fold.append(summary)
    rest.forEach((node) => fold.append(node))
    card.append(fold)

    // 제목에 붙은 원본 링크는 접기와 무관하다 — 누르면 카드가 같이
    // 접히거나 펴지지 않게 여기서 이벤트를 끊는다.
    summary.querySelectorAll('a').forEach((link) => {
      link.addEventListener('click', (event) => event.stopPropagation())
    })
  })

  document.querySelectorAll('.ops-card h4').forEach((title) => {
    // 이미 summary 안에 있는 소제목은 손대지 않는다(마크업으로 접어 둔 것).
    if (title.closest('summary')) return
    const parent = title.parentElement
    const body = []
    for (let node = title.nextElementSibling; node; node = node.nextElementSibling) {
      if (node.tagName === 'H4') break
      body.push(node)
    }
    // 내용이 없는 소제목(빈 상태 안내 위의 제목)은 접을 게 없다.
    if (!body.length) return

    const fold = document.createElement('details')
    fold.className = 'card-fold'
    // 제목에 건수가 붙는 소제목이 있다(Jira 보드의 '진행 중 16'). 글자를
    // 그대로 열쇠로 쓰면 티켓 하나만 움직여도 열쇠가 달라져 접어 둔 게
    // 도로 펴진다. 마크업이 data-fold-key 로 고정 열쇠를 줄 수 있게 한다.
    fold.dataset.fold = uniqueKey(
      cardName(title.closest('.ops-card')) +
        '|' +
        (title.dataset.foldKey || title.textContent.trim())
    )
    fold.open = true
    const summary = document.createElement('summary')
    const mark = document.createElement('span')
    mark.className = 'fold-mark'
    mark.setAttribute('aria-hidden', 'true')
    summary.append(mark)
    parent.insertBefore(fold, title)
    title.classList.add('fold-title')
    summary.append(title)
    fold.append(summary)
    body.forEach((node) => fold.append(node))
  })

  // 저장된 값이 있으면 그걸로 덮고, 없으면 마크업/기본값을 그대로 둔다.
  // 카드(.card-body)와 카드 안 소제목(.card-fold)을 한꺼번에 다룬다.
  document.querySelectorAll('details[data-fold]').forEach((fold) => {
    const key = fold.dataset.fold
    // 저장된 게 참/거짓일 때만 쓴다 — 깨진 값("false" 같은 글자)을 그대로
    // 넣으면 접어 둔 것이 펴진 채로 뜬다.
    if (typeof state[key] === 'boolean') fold.open = state[key]
    fold.addEventListener('toggle', () => {
      state[key] = fold.open
      save()
    })
  })
})()

// 광고 표 정렬. 고른 기준을 기억한다 — 스냅샷이 갱신되면 페이지가 다시 그려지는데, 매번 최신순으로 돌아가면
// 골라 봐야 소용이 없다.
;(() => {
  const KEY = 'ops-ads-sort'
  // 광고 화면에는 계정마다 표가 하나씩 있다. 표마다 따로 붙인다.
  document.querySelectorAll('.ops-section').forEach((section) => {
  const box = section.querySelector('[data-ads-sort]')
  const body = section.querySelector('[data-ads-table] tbody')
  if (!box || !body) return
  // 광고 행과 바로 뒤 상세 행을 한 단위로 잡는다. 정렬할 때 같은 DOM 노드를
  // 함께 옮기므로 펼침 상태(hidden, aria-expanded)도 그대로 남는다.
  const pairs = [...body.querySelectorAll('tr[data-ad-row]')].map((row) => ({
    row,
    detail: document.getElementById(row.dataset.detail),
  }))

  const apply = (mode) => {
    ;[...pairs]
      .sort((a, b) => {
        // 0은 실제 값이고 빈 문자열만 결측이다. 새 7일 조인 열도 매치가
        // 없으면 맨 아래로 보내되, 랜딩 0은 정상값으로 정렬에 남긴다.
        const aRaw = a.row.dataset[mode] || ''
        const bRaw = b.row.dataset[mode] || ''
        const aHasValue = aRaw !== ''
        const bHasValue = bRaw !== ''
        if (aHasValue !== bHasValue) return aHasValue ? -1 : 1
        // created 는 시각 문자열이라 그대로 비교하고, 나머지는 숫자다.
        const av = mode === 'created' ? aRaw : Number(aRaw)
        const bv = mode === 'created' ? bRaw : Number(bRaw)
        return av < bv ? 1 : av > bv ? -1 : 0
      })
      .forEach(({ row, detail }) => {
        body.append(row)
        if (detail) body.append(detail)
      })
    box.querySelectorAll('button').forEach((button) => {
      button.setAttribute('aria-pressed', String(button.dataset.sort === mode))
    })
  }

  const modes = [...box.querySelectorAll('button')].map((button) => button.dataset.sort)
  let saved = null
  try {
    saved = localStorage.getItem(KEY)
  } catch {
    // 저장이 막혀 있어도 누르는 것 자체는 된다.
  }
  if (saved && modes.includes(saved)) apply(saved)

  box.addEventListener('click', (event) => {
    const button = event.target.closest('button[data-sort]')
    if (!button) return
    apply(button.dataset.sort)
    try {
      localStorage.setItem(KEY, button.dataset.sort)
    } catch {}
  })

  body.addEventListener('click', (event) => {
    const button = event.target.closest('button[data-ad-detail-toggle]')
    if (!button) return
    const detail = document.getElementById(button.getAttribute('aria-controls'))
    if (!detail) return
    const expanded = button.getAttribute('aria-expanded') !== 'true'
    button.setAttribute('aria-expanded', String(expanded))
    detail.hidden = !expanded
  })
  })
})()
