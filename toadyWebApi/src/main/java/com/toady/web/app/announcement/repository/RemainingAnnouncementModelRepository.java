package com.toady.web.app.announcement.repository;

import com.toady.web.app.announcement.entity.RemainingAnnouncementModelEntity;
import com.toady.web.app.announcement.entity.id.AnnouncementModelId;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

/**
 * 잔여세대 공고의 주택형(TB_REMNDR_LTTOT_PBLANC_MDL) 저장소. 키는 (주택관리번호, 공고번호, 모델번호) 복합키 AnnouncementModelId.
 * 인터페이스만 선언하면 Spring Data JPA가 구현체를 만들어 준다. API는 읽기만 하고, 쓰기는 스케줄러가 한다.
 * 호출: AnnouncementDetailService(공고 상세의 models 목록).
 */
public interface RemainingAnnouncementModelRepository
        extends JpaRepository<RemainingAnnouncementModelEntity, AnnouncementModelId> {
    // 메서드 이름을 해석해 쿼리를 만든다(파생 쿼리).
    // where HOUSE_MANAGE_NO = ? and PBLANC_NO = ? order by MODEL_NO asc 와 같다.
    List<RemainingAnnouncementModelEntity> findByHouseManageNoAndPblancNoOrderByModelNoAsc(
            String houseManageNo, String pblancNo);
}
