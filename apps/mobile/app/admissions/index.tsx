import { AdmissionsBoard, AdmissionsScreen } from '@/components/admissions-board';

/** 홈의 「연기 입시」가 여는 화면. 본문은 커뮤니티 탭 「입시」 분류와 같다. */
export default function AdmissionsIndex() {
  return (
    <AdmissionsScreen>
      <AdmissionsBoard bottomSpace={0} />
    </AdmissionsScreen>
  );
}
