import { AdmissionsScreen, useAdmissionsBoard } from '@/components/admissions-board';

/** 홈의 「연기 입시」가 여는 화면. 본문은 커뮤니티 탭 「입시」 분류와 같다. */
export default function AdmissionsIndex() {
  const board = useAdmissionsBoard(0);
  return <AdmissionsScreen>{board}</AdmissionsScreen>;
}
