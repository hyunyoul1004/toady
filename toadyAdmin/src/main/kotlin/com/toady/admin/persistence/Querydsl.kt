package com.toady.admin.persistence

import com.querydsl.core.types.dsl.EntityPathBase
import com.querydsl.core.types.dsl.Expressions
import com.querydsl.core.types.dsl.StringPath
import com.querydsl.jpa.impl.JPAQueryFactory
import jakarta.persistence.EntityManager
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

/**
 * 관리자 DB 접근 규칙(JPA + QueryDSL).
 * - 조회는 QueryDSL(JPAQueryFactory)로 쓴다. 엔티티 매핑은 com.toady.admin.entity에 있다.
 * - 쿼리는 @Repository 클래스에만 둔다. 스프링이 @Repository에서 나온 JPA 예외를 DataAccessException으로 바꿔 주므로,
 *   서비스는 지금처럼 DataAccessException을 잡아 '테이블이 아직 없음(database.sql 미적용)'을 화면 일부만 비우는 것으로 처리한다.
 * - 값을 바꿀 때는 엔티티를 고쳐 저장하지 않고 바꿀 컬럼만 고르는 update 문을 쓴다. 관리자 DB 계정이 컬럼 단위 권한만 가진 테이블이 있기 때문이다.
 * - QueryDSL(JPQL)로 쓸 수 없는 것(MariaDB 한 문장 upsert, FROM 절 하위 쿼리)만 같은 EntityManager의 네이티브 SQL로 쓴다.
 */
@Configuration
class QuerydslConfig {
    // JPAQueryFactory: QueryDSL 쿼리를 만드는 시작점. 스프링이 주는 EntityManager는 트랜잭션마다 알맞은 것을 찾아 쓰는 공유 프록시라 빈 하나로 충분하다.
    @Bean
    fun jpaQueryFactory(em: EntityManager): JPAQueryFactory = JPAQueryFactory(em)
}

/** 저장소 공통 부분. 새 행 넣기는 여기서 한다. */
abstract class QuerydslRepository(
    protected val query: JPAQueryFactory,
    protected val em: EntityManager,
) {
    /**
     * 새 행을 넣는다. flush로 INSERT를 바로 보내 키 중복·권한 오류가 이 자리에서 DataAccessException으로 나오게 한다
     * (커밋 때까지 미루면 예외가 서비스의 catch를 지나친 뒤에 나온다).
     */
    @Transactional
    open fun <T : Any> insert(entity: T): T {
        em.persist(entity)
        em.flush()
        return entity
    }
}

/**
 * 테이블이 있는지 확인한다(database.sql 적용 전 환경에서 화면 일부만 숨기기 위해).
 * 행은 읽지 않는다(WHERE 1=0과 같은 조건). 진행 중인 트랜잭션 밖(NOT_SUPPORTED)에서 실행한다:
 * 트랜잭션 안에서 쿼리가 실패하면 Hibernate가 그 트랜잭션 전체를 되돌리기로 표시해, 확인만 했는데 뒤의 저장까지 실패하기 때문이다.
 */
@Repository
class TableCheck(
    private val query: JPAQueryFactory,
) {
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    fun exists(table: EntityPathBase<*>): Boolean =
        try {
            query
                .select(Expressions.ONE)
                .from(table)
                .where(Expressions.ONE.eq(0))
                .fetchFirst()
            true
        } catch (missing: DataAccessException) {
            false
        }
}

/**
 * 부분 일치 검색. 검색어의 %·_ 는 와일드카드가 아니라 글자 그대로 찾는다.
 * QueryDSL contains는 검색어의 %·_·! 를 ! 로 이스케이프해 LIKE '%…%' ESCAPE '!'로 보낸다.
 * \ 를 이스케이프 문자로 쓰지 않는 이유: MariaDB는 문자열 안의 \ 를 다시 특수 문자로 읽어 SQL이 깨질 수 있다.
 */
fun StringPath.containsText(keyword: String) = contains(keyword)
