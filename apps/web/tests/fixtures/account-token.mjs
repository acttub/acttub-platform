/** 서버가 주는 토큰과 같은 모양(JWT). 웹은 sub(계정 번호)로 세션의 주인을 가린다. 서명은 보지 않는다. */
export function tokenPair(id, turn = 1) {
  const token = (type) =>
    `h.${Buffer.from(JSON.stringify({ sub: id, token_type: type, jti: `${id}-${turn}` })).toString("base64url")}.s`;
  return { access_token: token("access"), refresh_token: token("refresh") };
}
