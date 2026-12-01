package com.toady.web.app.certify.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.*;

/**
 * packageName    : com.toady.web.app.certify.dto
 * fileName       : CertifyDTO
 * author         : youn
 * date           : 2022/06/11
 * description    : 인증 DTO
 * ===========================================================
 * DATE              AUTHOR             NOTE
 * -----------------------------------------------------------
 * 2022/06/11        youn       최초 생성
 *
 * 인증 관련 요청 본문과 서비스 내부 전달 값을 모은 클래스.
 * Save는 서비스 안에서만 쓰고, 나머지는 CertifyController가 @Valid로 검사하는 요청 본문이다.
 */
public class CertifyDTO {

    /**
     * 인증정보 등록.
     * certifyType: ACCOUNT(가입 인증) / FIND_PW(비밀번호 찾기), sendType: EMAIL.
     */
    // @Setter/@Getter: 접근자 생성. @AllArgsConstructor: 모든 필드 생성자. @NoArgsConstructor: 빈 생성자(PUBLIC)
    @Setter
    @Getter
    @AllArgsConstructor
    @NoArgsConstructor(access = AccessLevel.PUBLIC)
    public static class Save {

        private Long userSeq;

        private String userEmail;

        private String userNicName;

        private String certifyType;

        private String sendType;
    }

    /**
     * 이메일 인증 요청 DTO
     */
    @Setter
    @Getter
    @AllArgsConstructor
    @NoArgsConstructor(access = AccessLevel.PUBLIC)
    public static class CheckParam {

        // @NotBlank: 빈 값 거부. @Email: 이메일 형식. @Size: 길이 상한
        @NotBlank(message = "사용자 EMAIL을 넣어주세요.")
        @Email
        @Size(max = 100)
        private String userEmail;

        @NotBlank(message = "인증코드를 넣어주세요.")
        @Size(max = 50)
        private String certifyCode;

        /** 가입할 때 정한 비밀번호. 인증 링크만으로는 계정을 활성화하지 않는다(미인증 계정 선점 방지). */
        @NotBlank(message = "가입할 때 정한 비밀번호를 입력해 주세요.")
        @Size(max = 100)
        private String userPassword;

        public CheckParam(String userEmail, String certifyCode) {
            this.userEmail = userEmail;
            this.certifyCode = certifyCode;
        }
    }

    /**
     * 비밀번호 찾기 인증번호 요청 DTO.
     */
    @Setter
    @Getter
    @AllArgsConstructor
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class UserInfo {

        @NotBlank(message = "이메일을 입력해 주세요.")
        @Email(message = "올바른 이메일을 입력해 주세요.")
        @Size(max = 100)
        private String userEmail;
    }

    /**
     * 인증번호 확인 및 비밀번호 변경.
     */
    @Setter
    @Getter
    @AllArgsConstructor
    @NoArgsConstructor(access = AccessLevel.PROTECTED)
    public static class PasswordChange {

        @NotBlank(message = "이메일을 입력해 주세요.")
        @Email
        @Size(max = 100)
        private String userEmail;

        @NotBlank(message = "비밀번호를 입력해 주세요.")
        @Size(min = 6, max = 20, message = "비밀번호는 6~20자리 이내로 입력해주세요.")
        private String userPassword;

        @NotBlank(message = "비밀번호 확인을 입력해 주세요.")
        private String userPasswordConfirm;

        @NotBlank(message = "인증코드를 넣어주세요.")
        @Size(max = 50)
        private String certifyCode;
    }
}
