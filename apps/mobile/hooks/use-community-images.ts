import { useRef, useState } from 'react';

import { useOnMount } from '@/hooks/use-on-mount';
import { logEvent } from '@/lib/analytics';
import { takeAllowed, type DraftImage } from '@/lib/community';
import { discardPickedImages, uploadPickedImage } from '@/lib/community-image-picker';
import { runTask } from '@/lib/run-task';

let seq = 0;
const fresh = (uri: string): DraftImage => ({ key: `pick-${Date.now().toString(36)}-${++seq}`, uri, imageId: null, status: 'uploading' });

/**
 * 글쓰기 사진 줄(SOMA-873) — 고른 사진을 바로 뒤에서 올리고, 한 장씩 올리는 중·끝·실패를 들고 있는다.
 * 5장을 넘겨 고르면 앞에서부터 남은 자리만큼만 받는다. 실패한 사진은 `retry` 로 다시 올리고, `remove` 로 뺀다.
 * 화면이 닫히면 고른 사진의 기기 복사본을 지운다.
 */
export function useCommunityImages() {
  const [drafts, setDrafts] = useState<DraftImage[]>([]);
  /** 화면에 그린 것보다 앞선 지금 값. 여러 장이 거의 함께 끝나도 서로 덮지 않는다. */
  const now = useRef<DraftImage[]>([]);
  const picked = useRef<string[]>([]);
  useOnMount(() => () => discardPickedImages(picked.current));

  /** 줄을 통째로 바꾼다. 고치는 글의 기존 사진도 이걸로 채운다. */
  const reset = (next: DraftImage[]) => {
    now.current = next;
    setDrafts(next);
  };
  const mark = (key: string, part: Partial<DraftImage>) => reset(now.current.map((d) => (d.key === key ? { ...d, ...part } : d)));

  const upload = ({ key, uri }: DraftImage) => {
    mark(key, { status: 'uploading' });
    void runTask(
      async () => mark(key, { imageId: await uploadPickedImage(uri), status: 'done' }),
      () => {
        logEvent('community_image_upload_fail');
        mark(key, { status: 'failed' });
      },
    );
  };

  /** 고른 사진들을 줄 끝에 붙이고 올리기 시작한다. */
  const add = (uris: string[]) => {
    const allowed = takeAllowed(uris, now.current);
    // 자리가 없어 받지 못한 복사본은 바로 지운다.
    discardPickedImages(uris.slice(allowed.length));
    if (allowed.length === 0) return;
    const added = allowed.map(fresh);
    picked.current.push(...allowed);
    reset([...now.current, ...added]);
    added.forEach(upload);
    logEvent('community_image_add', { count: added.length });
  };

  const remove = (key: string) => {
    reset(now.current.filter((d) => d.key !== key));
    logEvent('community_image_remove');
  };

  const retry = (key: string) => {
    const draft = now.current.find((d) => d.key === key);
    if (draft?.status !== 'failed') return;
    logEvent('community_image_retry');
    upload(draft);
  };

  return { drafts, add, remove, retry, reset };
}
