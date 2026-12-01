package com.toady.web.core.util;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.stream.Collectors;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

/**
 * 시큐리티 관련 유틸 클래스
 * DB나 JWT에 "ROLE_USER,ROLE_ADMIN"처럼 쉼표로 저장된 권한 문자열과
 * 스프링 시큐리티의 GrantedAuthority 목록을 서로 바꾼다.
 *
 * @author youn
 */
public class SecUtils {

    /**
     * Convert
     *  - String -> List<GrantedAuthority>
     *
     * @param authoritiesStr
     * @return
     */
    public static List<GrantedAuthority> mapToGrantedAuthorities(String authoritiesStr) {
        return mapToGrantedAuthorities(Arrays.asList(authoritiesStr.split(",")));
    }

    /**
     * Convert
     *  - List<String> -> List<GrantedAuthority>
     *
     * @param authorities
     * @return
     */
    public static List<GrantedAuthority> mapToGrantedAuthorities(List<String> authorities) {
        return authorities.stream().map(SimpleGrantedAuthority::new).collect(Collectors.toList());
    }

    /**
     * 문자열로 가져오기
     *
     * @param authorities
     * @return
     */
    public static String getAuthorities(Collection<? extends GrantedAuthority> authorities) {
        return authorities.stream().map(GrantedAuthority::getAuthority).collect(Collectors.joining(","));
    }
}
