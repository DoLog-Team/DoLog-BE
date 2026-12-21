# 작품을 작가 계정에 연결 (두록 어드민)

v1에는 작가 로그인이 없어서 v1 작품은 계정 없는 작가(`artists.account_id = null`)에 연결되어 있다.
원하는 작가에 한해 두록 관리자가 작품을 v2 작가 계정에 직접 연결한다.
연결 근거로 쓸 데이터가 없으므로 자동 매칭은 하지 않는다.

관리자 화면 흐름:

1. `GET /api/accounts?role=ARTIST_ADMIN`으로 연결할 계정을 고른다.
2. `GET /api/artworks/admin?search=...`로 작품을 찾는다. 검색어는 작품 제목과 작가 국문 성명에 적용된다.
3. 작품마다 `artists` 중 `hasAccount: false`인 작가를 골라 아래 API로 보낸다.

## GET /api/artworks/admin (응답 필드 추가)

- 기존 응답에 작품별 `artists`를 추가한다. `artistNames`는 그대로 유지한다.

```json
{
  "artworkId": "UUID",
  "title": "작품명",
  "artistNames": ["김두록", "이공동"],
  "artists": [
    { "artistId": "UUID", "nameKo": "김두록", "hasAccount": false },
    { "artistId": "UUID", "nameKo": "이공동", "hasAccount": true }
  ]
}
```

- `hasAccount`: 작가에 계정이 연결되어 있는지 여부. `false`인 작가만 계정 연결 대상이다.

## PATCH /api/artworks/admin/account-link

- 인증: `Authorization: Bearer <accessToken>`, DOLOG_ADMIN 전용
- `accountId`: 작품을 연결할 작가 계정. 활성 상태의 ARTIST_ADMIN이고 작가(Artist)가 있어야 한다.
- `artworks`: 1개 이상. 항목마다 `artworkId`와 그 작품에서 바꿀 기존 작가 `artistId`를 보낸다.
- 공동 작품은 바꿀 작가를 항목마다 지정한다. 같은 `(artworkId, artistId)`가 중복되면 한 번만 처리한다.

```json
{
  "accountId": "UUID",
  "artworks": [
    { "artworkId": "UUID", "artistId": "UUID" },
    { "artworkId": "UUID", "artistId": "UUID" }
  ]
}
```

- 성공: HTTP 200, 응답 data는 `null`.
- 작품-작가 연결의 작가와 프로필을 계정 작가와 그 공통 프로필로 바꾼다. 작가 역할(`artistRole`)은 유지한다.
- 지정하지 않은 공동 작가의 연결은 바꾸지 않는다.
- 작품이 전시에 속해 있으면 계정 작가를 그 전시에 참여(JOINED) 상태로 등록한다.
  이전 참여 이력(PENDING, DENIED, WITHDRAWN, REMOVED)이 있으면 JOINED로 복구한다. 삭제된 전시는 건너뛴다. 알림은 보내지 않는다.
- 기존 v1 작가 행과 그 프로필(소개, 이미지, SNS), 전시 참여 기록은 그대로 남는다.
- 항목 중 하나라도 실패하면 전체가 취소된다.

| HTTP | 코드 | 상황 |
|---|---|---|
| 400 | - | `accountId` 누락, `artworks`가 비어 있음, `artworkId`/`artistId` 누락 |
| 401 | - | 비로그인 또는 유효하지 않은 토큰 |
| 403 | - | DOLOG_ADMIN이 아닌 계정 |
| 404 | `ARTIST_404_ACCOUNT_NOT_FOUND` | 계정이 없음 |
| 409 | `ARTIST_409_ACCOUNT_NOT_ELIGIBLE` | ARTIST_ADMIN이 아니거나 비활성 계정 |
| 404 | `ARTIST_404` | 계정에 작가(Artist)가 없음 |
| 404 | `ARTWORK_006` | 작품이 없거나 그 작품에 해당 작가가 연결되어 있지 않음 |
| 409 | `ARTWORK_030` | 바꾸려는 작가가 이미 계정이 있는 작가임 |
| 409 | `ARTWORK_017` | 계정 작가가 이미 그 작품에 연결되어 있음 |

## DB

스키마 변경은 없다. `artwork_artist_maps.artist_id/artist_profile_id`를 바꾸고 `exhibition_artist_map`에 참여 행을 추가하거나 상태를 바꾼다.
