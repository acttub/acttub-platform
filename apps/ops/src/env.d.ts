declare namespace App {
  /** 문(lib/gate.ts)이 화면에 넘기는 것. 본문은 한 번만 읽을 수 있어 화면은 여기 담긴 양식을 쓴다. */
  interface Locals {
    form?: FormData
    login?: { title: string; status?: number; message?: string }
  }
}
