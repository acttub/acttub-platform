import { act, renderHook } from '@testing-library/react-native';

import { type Page, usePagedList } from '@/hooks/use-paged-list';
import { keptRead } from '@/lib/kept-reads';

type Row = { id: string; note?: string };
const rows = (...ids: string[]): Row[] => ids.map((id) => ({ id }));
const idOf = (row: Row) => row.id;
const ids = (items: Row[] | null) => items?.map(idOf) ?? null;

/** 답을 손으로 돌려주는 서버. */
function server() {
  const calls: { cursor?: string; reply: (page: Page<Row>) => Promise<void>; fail: (error: unknown) => Promise<void> }[] = [];
  const fetch = (cursor?: string) =>
    new Promise<Page<Row>>((resolve, reject) => {
      calls.push({ cursor, reply: (page) => act(async () => resolve(page)), fail: (error) => act(async () => reject(error)) });
    });
  return { calls, fetch };
}

async function open(first: ReturnType<typeof server>, options: { isExpired?: (e: unknown) => boolean; initial?: Page<Row> } = {}) {
  const view = await renderHook(({ fetch }: { fetch: typeof first.fetch | null }) => usePagedList<Row>(fetch, { idOf, ...options }), {
    initialProps: { fetch: first.fetch as typeof first.fetch | null },
  });
  const run = (name: 'refresh' | 'loadMore' | 'pull') => act(async () => void view.result.current[name]());
  return { ...view, run, now: () => view.result.current };
}

test('다음 쪽을 이어 붙이되 이미 있는 것은 빼고, 받는 중에는 또 받지 않는다', async () => {
  const s = server();
  const { run, now } = await open(s);
  expect(now().items).toBeNull();
  await run('refresh');
  await s.calls[0].reply({ items: rows('a', 'b'), next: 'p2' });
  await run('loadMore');
  await run('loadMore');
  expect(s.calls).toHaveLength(2);
  expect(s.calls[1].cursor).toBe('p2');
  expect(now().loadingMore).toBe(true);
  await s.calls[1].reply({ items: rows('b', 'c'), next: null });
  expect(ids(now().items)).toEqual(['a', 'b', 'c']);
  expect(now()).toMatchObject({ hasMore: false, loadingMore: false });
  await run('loadMore');
  expect(s.calls).toHaveLength(2);
});

test('목록을 바꾸면 앞 목록을 바로 치우고, 늦게 온 앞 답과 그 부가 값은 쓰지 않는다', async () => {
  const likes = server();
  const latest = server();
  const { run, now, rerender } = await open(likes);
  await run('refresh');
  await rerender({ fetch: latest.fetch });
  await run('refresh');
  await latest.calls[0].reply({ items: rows('new'), next: null });
  const onUsed = jest.fn();
  await likes.calls[0].reply({ items: rows('old'), next: 'p2', onUsed });
  expect(ids(now().items)).toEqual(['new']);
  expect(onUsed).not.toHaveBeenCalled();

  await rerender({ fetch: likes.fetch });
  expect(now().items).toBeNull();
});

test('처음부터 다시 받는 사이 늦게 온 다음 쪽은 버리고, 새 목록의 다음 쪽은 받을 수 있다', async () => {
  const s = server();
  const { run, now } = await open(s);
  await run('refresh');
  await s.calls[0].reply({ items: rows('a'), next: 'p2' });
  await run('loadMore');
  await run('refresh');
  await s.calls[2].reply({ items: rows('x'), next: 'q2' });
  await run('loadMore');
  expect(s.calls[3].cursor).toBe('q2');
  await s.calls[1].reply({ items: rows('b'), next: null });
  expect(ids(now().items)).toEqual(['x']);
  expect(now().loadingMore).toBe(true);
  await s.calls[3].reply({ items: rows('y'), next: null });
  expect(ids(now().items)).toEqual(['x', 'y']);
});

test('다시 받는 중에 부탁한 다음 쪽은 새 첫 쪽이 이어질 자리가 같을 때만 붙인다', async () => {
  const s = server();
  const { run, now } = await open(s);
  await run('refresh');
  await s.calls[0].reply({ items: rows('a'), next: 'p2' });
  await run('loadMore');
  await s.calls[1].reply({ items: rows('b'), next: 'p3' });

  await run('refresh');
  await run('loadMore');
  expect(s.calls[3].cursor).toBe('p3');
  await s.calls[2].reply({ items: rows('a'), next: 'p2' });
  await s.calls[3].reply({ items: rows('c'), next: null });
  expect(ids(now().items)).toEqual(['a']);
  expect(now()).toMatchObject({ hasMore: true, loadingMore: false });

  await run('refresh');
  await run('loadMore');
  expect(s.calls[5].cursor).toBe('p2');
  await s.calls[4].reply({ items: rows('a'), next: 'p2' });
  await s.calls[5].reply({ items: rows('b'), next: 'p3' });
  expect(ids(now().items)).toEqual(['a', 'b']);
});

test('처음 받기가 실패하면 목록이 없고, 다시 받기나 다음 쪽이 실패하면 보던 목록을 남긴다', async () => {
  const s = server();
  const { run, now } = await open(s);
  await run('refresh');
  await s.calls[0].fail('offline');
  expect(now()).toMatchObject({ items: null, error: 'offline' });

  await run('refresh');
  expect(now().error).toBeNull();
  await s.calls[1].reply({ items: rows('a'), next: 'p2' });
  await run('refresh');
  await s.calls[2].fail('offline');
  expect(ids(now().items)).toEqual(['a']);
  expect(now().error).toBe('offline');

  await run('loadMore');
  await s.calls[3].fail('slow');
  expect(ids(now().items)).toEqual(['a']);
  expect(now()).toMatchObject({ error: 'slow', hasMore: true, loadingMore: false });
});

test('커서가 만료되면 처음부터 다시 받는다', async () => {
  const s = server();
  const { run, now } = await open(s, { isExpired: (e) => e === 'expired' });
  await run('refresh');
  await s.calls[0].reply({ items: rows('a'), next: 'p2' });
  await run('loadMore');
  await s.calls[1].fail('expired');
  expect(s.calls[2].cursor).toBeUndefined();
  await s.calls[2].reply({ items: rows('b'), next: null });
  expect(ids(now().items)).toEqual(['b']);
  expect(now()).toMatchObject({ error: null, loadingMore: false });
});

test('커서가 만료되면 남은 첫 쪽을 쓰지 않는다. 거기에는 만료된 커서가 들어 있다', async () => {
  const s = server();
  const fetch = (cursor?: string) =>
    cursor ? s.fetch(cursor) : keptRead('screen', 'first', '/v2/challenges/c1/entries', () => s.fetch(), JSON.stringify);
  const { run, now } = await open({ ...s, fetch }, { isExpired: (e) => e === 'expired' });
  await run('refresh');
  await s.calls[0].reply({ items: rows('a'), next: 'p2' });
  await run('loadMore');
  await s.calls[1].fail('expired');
  await s.calls[2].reply({ items: rows('b'), next: 'q2' });
  expect(ids(now().items)).toEqual(['b']);
  await run('loadMore');
  expect(s.calls[3].cursor).toBe('q2');
});

test('받아 둔 것으로 먼저 그리고, 화면에서 고친 것을 목록에 반영한다', async () => {
  const s = server();
  const { run, now } = await open(s, { initial: { items: rows('a', 'b'), next: 'p2' } });
  expect(ids(now().items)).toEqual(['a', 'b']);
  await act(async () => now().setItems((items) => items.filter((row) => row.id !== 'a')));
  expect(ids(now().items)).toEqual(['b']);
  await run('pull');
  expect(now().pulling).toBe(true);
  await s.calls[0].reply({ items: rows('c'), next: null });
  expect(now().pulling).toBe(false);
});

test('받을 것이 없으면 묻지 않는다', async () => {
  const s = server();
  const { run, now, rerender } = await open(s);
  await rerender({ fetch: null });
  await run('refresh');
  await run('loadMore');
  expect(s.calls).toHaveLength(0);
  expect(now()).toMatchObject({ items: null, error: null, hasMore: false });
});
