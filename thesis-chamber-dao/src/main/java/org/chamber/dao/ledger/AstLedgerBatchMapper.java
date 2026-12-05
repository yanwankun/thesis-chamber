package org.chamber.dao.ledger;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Update;
import java.time.LocalDateTime;
import org.chamber.dao.ledger.AstLedgerBatch;

@Mapper
public interface AstLedgerBatchMapper extends BaseMapper<AstLedgerBatch> {
    @Update("""
            UPDATE ast_ledger_batch
               SET state = 'REPLAYING', lease_token = #{token}, lease_until = #{until},
                   attempt_no = attempt_no + 1, updated_at = CURRENT_TIMESTAMP
             WHERE id = #{id}
               AND state IN ('PENDING','REPLAYING','REBUILDING','RECONCILING')
               AND (lease_until IS NULL OR lease_until < #{now} OR lease_token = #{token})
            """)
    int claim(@Param("id") Long id,
              @Param("token") String token,
              @Param("until") LocalDateTime until,
              @Param("now") LocalDateTime now);

    @Update("""
            UPDATE ast_ledger_batch
               SET state = #{state}, result_body = #{resultBody}, error_body = #{errorBody},
                   published_version = #{publishedVersion}, lease_token = NULL, lease_until = NULL,
                   updated_at = CURRENT_TIMESTAMP
             WHERE id = #{id} AND lease_token = #{token}
            """)
    int finish(@Param("id") Long id,
               @Param("token") String token,
               @Param("state") String state,
               @Param("resultBody") String resultBody,
               @Param("errorBody") String errorBody,
               @Param("publishedVersion") Long publishedVersion);
}
