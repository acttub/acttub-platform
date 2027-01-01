/** 적는 화면들이 함께 쓰는 것: 고른 것에 따라 칸을 보이고 감추기, 파일을 올려 그 이름을 담아 두기. */
import { $$, postImage } from './client'

/** `data-when="이름=값,값"` 인 칸은 그 값을 골랐을 때만 보인다. 감춘 칸은 보내지 않고 꼭 적어야 하는 것에서도 빠진다. */
export function showWhen(form: HTMLFormElement): void {
  const data = new FormData(form)
  for (const box of $$('[data-when]', form)) {
    const [name, values] = box.dataset.when!.split('=')
    const shown = data.getAll(name).some((value) => values.split(',').includes(String(value)))
    box.hidden = !shown
    $$<HTMLInputElement>('input, textarea, select', box).forEach((input) => { input.disabled = !shown })
  }
}

/** 고른 그림을 올리고 받은 이름을 `into` 에 담는다. 실패하면 까닭을 `line` 에 적고 아무것도 바꾸지 않는다. */
export async function sendImage(path: string, file: File, into: HTMLInputElement, line: HTMLElement): Promise<boolean> {
  line.className = 'help'
  line.textContent = '올리고 있어요…'
  try {
    into.value = (await postImage(path, file)).key
    line.textContent = file.name
    return true
  } catch (error) {
    line.className = 'wrong'
    line.textContent = (error as Error).message
    return false
  }
}
