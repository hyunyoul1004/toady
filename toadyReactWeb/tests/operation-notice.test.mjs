import test from 'node:test';
import assert from 'node:assert/strict';
import { noticeText, untilText } from '../src/features/account/operationNoticeText.ts';

test('운영 안내 문구는 종류·기간·사유만 쓴다', () => {
  const ban = noticeText({
    kind: 'STORY_BAN',
    reason: '통장·전매 거래',
    endAt: `${new Date().getFullYear()}-11-23T14:05:00`,
  });
  // 올해 날짜라 해를 빼고 보여 준다(다른 해는 아래 untilText 테스트).
  assert.match(ban.body, /통장·전매 거래 사유로 11월 23일 14:05까지/);
  assert.match(noticeText({ kind: 'STORY_BAN', reason: '홍보·광고', endAt: null }).body, /쓸 수 없는 계정/);
  assert.match(noticeText({ kind: 'NICKNAME_RESET' }).title, /닉네임/);
  assert.match(noticeText({ kind: 'WARNING', reason: '욕설·괴롭힘' }).body, /욕설·괴롭힘 관련 신고/);
  assert.match(noticeText({}).body, /운영 정책 위반/);
});

test('정지 끝나는 시각: 서버 Sanctions.untilText와 같은 모양', () => {
  const now = new Date(2026, 11, 4, 10, 0);
  // 기한 없는 정지(관리자 사이트의 2099년 표시)와 읽을 수 없는 값은 null.
  assert.equal(untilText('2099-12-31T23:59', now), null);
  assert.equal(untilText('2099-12-31T23:59:59', now), null);
  assert.equal(untilText(null, now), null);
  assert.equal(untilText('', now), null);
  assert.equal(untilText('언젠가', now), null);
  // 올해면 해를 빼고, 다른 해면 해를 붙인다.
  assert.equal(untilText('2026-12-24T09:05', now), '12월 24일 09:05');
  assert.equal(untilText('2027-01-03T18:30:00', now), '2027년 1월 3일 18:30');
  // 이야기 쓰기 정지 안내도 같은 문구를 쓴다. 2099년은 기한 없는 문구.
  assert.match(noticeText({ kind: 'STORY_BAN', endAt: '2099-12-31T23:59' }).body, /쓸 수 없는 계정/);
});
