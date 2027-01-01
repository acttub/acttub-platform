import { Linking } from 'react-native';

import { openExternal } from '@/lib/open-external';

const openURL = jest.spyOn(Linking, 'openURL');
beforeEach(() => openURL.mockReset().mockResolvedValue(undefined));

test('http(s) 주소만 열고, 전화나 다른 앱을 여는 주소는 열지 않는다', async () => {
  await openExternal('https://example.com/a?b=1');
  await openExternal('http://example.com');
  expect(openURL.mock.calls).toEqual([['https://example.com/a?b=1'], ['http://example.com']]);

  openURL.mockClear();
  for (const url of ['tel:0212345678', 'mailto:a@example.com', 'sms:1', 'actingapp://messages', 'intent://x', 'javascript:alert(1)', '', null, undefined]) await openExternal(url);
  expect(openURL).not.toHaveBeenCalled();
});

test('열지 못해도 던지지 않는다', async () => {
  openURL.mockRejectedValue(new Error('no browser'));
  await expect(openExternal('https://example.com')).resolves.toBeUndefined();
});
