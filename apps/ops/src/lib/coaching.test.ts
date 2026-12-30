import { describe, expect, it } from 'vitest'
import { row, snapshot } from '../test/snapshot'
import { closeReasonLabel, coachOutcome, deriveCoaching } from './coaching'

describe('coaching', () => {
  it('열린 채 남은 대화는 "대화 중 멈춤"이다', () => {
    expect(coachOutcome(row({ coach_status: 'open' })).label).toBe('대화 중 멈춤')
    expect(coachOutcome(row({ status: 'failed' })).label).toBe('분석 실패')
    expect(coachOutcome(row({ coach_session_id: null })).label).toBe('대화 안 시작')
  })
  it('정상 완료와 입력 거절, 시스템 실패, 사유 불명을 따로 집계한다', () => {
    expect(coachOutcome(row({ close_reason: 'purpose_closed' }))).toEqual({ label: '목적별 코칭 완료', level: 'good' })
    expect(coachOutcome(row({ close_reason: 'input_rejected' }))).toEqual({ label: '입력 거절', level: 'warn' })
    expect(coachOutcome(row({ close_reason: 'system_failure' }))).toEqual({ label: '종료 응답 생성 실패', level: 'bad' })
    expect(coachOutcome(row({ close_reason: 'unknown' }))).toEqual({ label: '종료 사유 불명', level: 'warn' })
    // 기존 사유와 우선순위는 그대로다.
    expect(coachOutcome(row({ close_reason: 'exhausted' }))).toEqual({ label: '코치가 마무리', level: 'good' })
    expect(coachOutcome(row({ close_reason: 'limit' }))).toEqual({ label: '턴 한도로 끝', level: 'info' })
    expect(coachOutcome(row({ close_reason: 'user_ended' }))).toEqual({ label: '배우가 끝냄', level: 'info' })
    expect(coachOutcome(row({ close_reason: null }))).toEqual({ label: '마무리', level: 'good' })
    expect(coachOutcome(row({ status: 'failed', close_reason: 'system_failure' })).label).toBe('분석 실패')
    expect(coachOutcome(row({ coach_status: 'open', close_reason: 'unknown' })).label).toBe('대화 중 멈춤')

    const coaching = deriveCoaching(snapshot([
      row({ close_reason: 'purpose_closed' }),
      row({ close_reason: 'input_rejected' }),
      row({ close_reason: 'system_failure' }),
      row({ close_reason: 'unknown' }),
      row({ close_reason: 'unknown' }),
      row({ close_reason: 'exhausted' }),
    ]), null)
    expect(Object.fromEntries(coaching.outcomes.map((outcome) => [outcome.label, outcome.count]))).toEqual({
      '목적별 코칭 완료': 1,
      '입력 거절': 1,
      '종료 응답 생성 실패': 1,
      '종료 사유 불명': 2,
      '코치가 마무리': 1,
    })
  })
  it('종료 사유 표시 이름은 아는 값만 바꾸고 나머지는 그대로 둔다', () => {
    expect(closeReasonLabel('purpose_closed')).toBe('목적별 코칭 완료')
    expect(closeReasonLabel('input_rejected')).toBe('입력 거절')
    expect(closeReasonLabel('system_failure')).toBe('종료 응답 생성 실패')
    expect(closeReasonLabel('unknown')).toBe('종료 사유 불명')
    expect(closeReasonLabel('gap_stated')).toBe('gap_stated')
    expect(closeReasonLabel('진행 중')).toBe('진행 중')
    expect(closeReasonLabel('사유 없음')).toBe('사유 없음')
    expect(closeReasonLabel('constructor')).toBe('constructor')
    expect(closeReasonLabel(null)).toBe('')
  })
  it('마무리율은 코치 대화가 있는 세션 기준', () => {
    const coaching = deriveCoaching(snapshot([row({}), row({ coach_status: 'open' }), row({ coach_session_id: null })]), null)
    expect(coaching).toMatchObject({ sessions: 3, withCoach: 2, closed: 1, stuck: 1, closeRate: 50 })
  })
})
