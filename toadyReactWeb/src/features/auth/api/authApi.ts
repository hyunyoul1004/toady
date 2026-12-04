/**
 * @file authApi.ts
 * @description 회원 계정 및 인증 관련 API 통신 모듈
 * 로그인(LoginPage)·가입(SignUp)·메일 인증(SignUpCertify)·비밀번호 찾기(FindPassword) 화면이 쓴다.
 * 여기는 요청만 보내고, 받은 토큰을 저장하는 일은 useAuthStore.login이 한다.
 */
import apiClient from '@/api/client';
import type { ResData } from '@/api/client';

/** 요청 본문(화면이 모은 입력값. 필드 검증은 서버가 한다). */
type Body = Record<string, unknown>;

// 로그인·가입·메일 인증은 기존 세션 토큰 없이 처리한다.
const publicPost = <T>(endpoint: string, body: Body): Promise<ResData<T>> =>
  apiClient.post<ResData<T>>(endpoint, body, { auth: false });

export const authApi = {
  /**
   * 로그인 API
   * POST /webApi/user/login
   * 성공하면 data.accessToken에 액세스 토큰(JWT)이 들어 있다(LoginPage가 useAuthStore.login에 넘긴다).
   */
  async login({
    userEmail,
    userPassword,
  }: {
    userEmail: string;
    userPassword: string;
  }): Promise<ResData<{ accessToken?: string }>> {
    return publicPost<{ accessToken?: string }>('/webApi/user/login', { userEmail, userPassword });
  },

  /**
   * 회원가입 API
   * POST /webApi/user/regUser
   */
  async register(params: Body): Promise<ResData<unknown>> {
    return publicPost<unknown>('/webApi/user/regUser', params);
  },

  /**
   * 회원가입 이메일 인증 확인
   * POST /webApi/certify/certify-check
   */
  async verifyEmail(params: Body): Promise<ResData<unknown>> {
    return publicPost<unknown>('/webApi/certify/certify-check', params);
  },

  /**
   * 가입 인증 메일 다시 보내기
   * POST /webApi/certify/resend-account-verification
   */
  async resendAccountVerification(userEmail: string): Promise<ResData<unknown>> {
    return publicPost<unknown>('/webApi/certify/resend-account-verification', { userEmail });
  },

  /**
   * 비밀번호 찾기 인증번호 요청
   * POST /webApi/certify/find-password-request-certify
   */
  async requestPasswordReset(params: Body): Promise<ResData<unknown>> {
    return publicPost<unknown>('/webApi/certify/find-password-request-certify', params);
  },

  /**
   * 비밀번호 변경 확인
   * POST /webApi/certify/certify-confrim-and-password-change
   */
  async confirmPasswordChange(params: Body): Promise<ResData<unknown>> {
    return publicPost<unknown>('/webApi/certify/certify-confrim-and-password-change', params);
  },
};

export default authApi;
