import { CONTACT_EMAIL } from '../legal/legalContent.js';

/** 운영 안내 문구. 회원에게는 종류·기간·사유만 보여 준다(관리자 메모는 서버가 보내지 않는다). 쓰는 곳: OperationNotices. */
/** 관리자 사이트의 '기한 없음' 표시. 이 해 이후에 끝나는 정지는 기한 없는 정지로 본다(서버 Sanctions.INDEFINITE_YEAR와 같다). */
const INDEFINITE_YEAR = 2099;

/**
 * 정지가 끝나는 시각 문구. 서버 Sanctions.untilText와 같은 모양이다.
 * 서버 날짜('YYYY-MM-DDTHH:mm' 또는 초까지)를 올해면 '3월 5일 18:00', 다른 해면 '2027년 3월 5일 18:00'으로 바꾼다.
 * 비었거나 읽을 수 없거나 기한 없는 정지(2099년 이후)면 null.
 */
export function untilText(value: string | null | undefined, now: Date = new Date()): string | null {
  if (!value) return null;
  const date = new Date(value.length === 16 ? `${value}:00` : value);
  if (Number.isNaN(date.getTime()) || date.getFullYear() >= INDEFINITE_YEAR) return null;
  const time = `${date.getMonth() + 1}월 ${date.getDate()}일 ${String(date.getHours()).padStart(2, '0')}:${String(date.getMinutes()).padStart(2, '0')}`;
  return date.getFullYear() === now.getFullYear() ? time : `${date.getFullYear()}년 ${time}`;
}

/**
 * 안내 종류별 제목·본문. STORY_BAN(이야기 쓰기 정지)은 끝나는 날이 없으면 영구 정지 문구,
 * NICKNAME_RESET(닉네임 초기화), 그 밖(WARNING)은 경고 문구.
 */
/** 운영 안내 한 건(서버 응답). kind: STORY_BAN · NICKNAME_RESET · WARNING. endAt은 'YYYY-MM-DDTHH:mm[:ss]'. */
export interface OperationNotice {
  kind?: string;
  reason?: string | null;
  endAt?: string | null;
}
export function noticeText(item: OperationNotice = {}): { title: string; body: string } {
  const reason = item.reason || '운영 정책 위반';
  if (item.kind === 'STORY_BAN') {
    const end = untilText(item.endAt);
    return {
      title: '이야기 쓰기가 제한됐어요',
      body: end
        ? `${reason} 사유로 ${end}까지 이야기와 답글을 쓸 수 없어요. 공고 보기와 저장은 그대로 쓸 수 있어요.`
        : `${reason} 사유로 이야기와 답글을 쓸 수 없는 계정이에요. 문의는 ${CONTACT_EMAIL}으로 보내 주세요.`,
    };
  }
  if (item.kind === 'NICKNAME_RESET') {
    return {
      title: '닉네임이 기본값으로 바뀌었어요',
      body: '닉네임이 운영 정책에 맞지 않아 회원 번호로 바꿨어요. 내 정보에서 새 닉네임을 정해 주세요.',
    };
  }
  return {
    title: '운영 정책 안내',
    body: `${reason} 관련 신고가 확인되어 안내드려요. 같은 일이 반복되면 이야기 쓰기나 쪽지 보내기가 제한될 수 있어요.`,
  };
}
