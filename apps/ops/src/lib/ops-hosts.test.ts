import { describe, expect, it } from 'vitest'
import { OPS_HOSTS, parseOpsHosts } from './ops-hosts'

describe('빌드 환경의 호스트 읽기', () => {
  it('값이 없으면 운영 주소다', () => {
    const prod = { site: 'ops.acttub.com', ads: ['ad.acttub.com', 'ads.acttub.com'] }
    expect(parseOpsHosts({})).toEqual(prod)
    expect(parseOpsHosts({ OPS_HOST: '', OPS_ADS_HOSTS: '' })).toEqual(prod)
    expect(OPS_HOSTS).toEqual(prod)
  })

  it('넣은 값을 순서대로 쓰고 쉼표 옆 공백은 뗀다', () => {
    expect(parseOpsHosts({ OPS_HOST: 'dev-ops.example.test', OPS_ADS_HOSTS: 'dev-ad.example.test' }))
      .toEqual({ site: 'dev-ops.example.test', ads: ['dev-ad.example.test'] })
    expect(parseOpsHosts({ OPS_HOST: 'ops.example.test', OPS_ADS_HOSTS: 'ad.example.test, ads.example.test' }))
      .toEqual({ site: 'ops.example.test', ads: ['ad.example.test', 'ads.example.test'] })
  })

  it('하나만 넣으면 멈춘다', () => {
    expect(() => parseOpsHosts({ OPS_HOST: 'dev-ops.example.test' })).toThrow(/OPS_ADS_HOSTS/)
    expect(() => parseOpsHosts({ OPS_ADS_HOSTS: 'dev-ad.example.test' })).toThrow(/OPS_HOST/)
  })

  it.each([
    ['대문자', 'Ops.example.test', 'ad.example.test'],
    ['주소 형식', 'https://ops.example.test', 'ad.example.test'],
    ['포트', 'ops.example.test:4321', 'ad.example.test'],
    ['빈 항목', 'ops.example.test', 'ad.example.test,'],
    ['끝 점', 'ops.example.test', 'ad.example.test.'],
    ['밑줄', 'ops.example.test', 'ad_1.example.test'],
  ])('호스트 이름이 아니면 멈춘다(%s)', (_, site, ads) => {
    expect(() => parseOpsHosts({ OPS_HOST: site, OPS_ADS_HOSTS: ads })).toThrow(/호스트 이름이 아닌/)
  })

  it('같은 호스트가 두 번 있으면 멈춘다', () => {
    expect(() => parseOpsHosts({ OPS_HOST: 'ops.example.test', OPS_ADS_HOSTS: 'ad.example.test,ad.example.test' })).toThrow(/두 번/)
    expect(() => parseOpsHosts({ OPS_HOST: 'ops.example.test', OPS_ADS_HOSTS: 'ad.example.test,ops.example.test' })).toThrow(/두 번/)
  })
})
