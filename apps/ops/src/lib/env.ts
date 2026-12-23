/**
 * 서버에서만 쓰는 환경변수를 읽는다.
 *
 * ⚠️ `import.meta.env.X` 를 쓰면 안 된다. Vite 가 **빌드 시점에 값을 박아 넣기** 때문에,
 * Vercel 대시보드에서 나중에 넣은 값은 런타임에 undefined 로 남는다.
 * (실제로 이것 때문에 /admin 로그인이 500 으로 죽었다.)
 * 런타임 값은 `process.env` 에 있다.
 *
 * PUBLIC_ 접두어가 붙은 것(브라우저로 나가는 값)은 여기 대상이 아니다.
 */
export function env(name: string): string | undefined {
  const fromProcess =
    typeof process !== 'undefined' ? process.env?.[name] : undefined
  if (fromProcess) return fromProcess
  // 로컬 개발(.env)에서는 import.meta.env 로도 들어온다.
  return (import.meta.env as Record<string, string | undefined>)[name]
}

export function requireEnv(name: string): string {
  const v = env(name)
  if (!v) throw new Error(`${name} 환경변수가 없습니다.`)
  return v
}

/**
 * 서버가 부르는 acttub API 주소(`path` 는 `/` 로 시작). 내부망 주소일 수 있어 사람이 누르는 공개 링크는 여기서 만들지 않는다.
 */
export function acttubApiUrl(path: string): string {
  return `${(env('ACTTUB_API_BASE') || 'https://acttub.com').replace(/\/+$/, '')}${path}`
}
