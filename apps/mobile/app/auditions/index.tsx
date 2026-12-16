import { Redirect } from 'expo-router';

/**
 * 옛 오디션 공고 화면 주소. 공고 목록은 커뮤니티 탭 「오디션」 분류로 옮겼다(SOMA-1268, components/audition-board).
 * `app_path='/auditions'` 로 저장된 우리 앱 광고와 옛 링크가 없는 화면을 열지 않게 그 분류로 넘기기만 한다.
 * 옛 앱(1.2.x 이하)에는 이 주소의 목록 화면이 있어서, 광고 경로는 `/auditions` 하나로 두 앱 모두 오디션에 닿는다.
 */
export default function AuditionsRedirect() {
  return <Redirect href={{ pathname: '/community', params: { section: 'auditions' } }} />;
}
