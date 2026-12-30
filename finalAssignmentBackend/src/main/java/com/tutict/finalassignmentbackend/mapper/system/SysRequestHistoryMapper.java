package com.tutict.finalassignmentbackend.mapper.system;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tutict.finalassignmentbackend.entity.system.SysRequestHistory;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.LocalDateTime;
import java.util.List;

@Mapper
public interface SysRequestHistoryMapper extends BaseMapper<SysRequestHistory> {
    @Select("SELECT * FROM sys_request_history WHERE idempotency_key = #{idempotencyKey} LIMIT 1")
    SysRequestHistory selectByIdempotencyKey(@Param("idempotencyKey") String idempotencyKey);

    @Select("SELECT * FROM sys_request_history WHERE idempotency_key = #{idempotencyKey} LIMIT 1 FOR UPDATE")
    SysRequestHistory selectCurrentByIdempotencyKey(@Param("idempotencyKey") String idempotencyKey);

    @Select("""
            SELECT h.*
            FROM sys_request_history h
            JOIN sys_user u ON u.user_id = h.user_id
            WHERE u.username = #{username}
            ORDER BY h.updated_at DESC
            LIMIT #{size} OFFSET #{offset}
            """)
    List<SysRequestHistory> selectByUsername(@Param("username") String username,
                                             @Param("offset") long offset,
                                             @Param("size") long size);

    /**
     * Conditional claim of a request-history key for retry: only one concurrent retry may move the
     * observed row (status + updated_at snapshot) back to PROCESSING. Returns 0 when another
     * request already claimed or changed the row.
     */
    @Update("""
            UPDATE sys_request_history
            SET business_status = 'PROCESSING',
                business_type = #{businessType},
                request_method = #{requestMethod},
                request_url = #{requestUrl},
                request_params = #{requestParams},
                business_id = #{businessId},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND deleted_at IS NULL
              AND business_status = #{expectedStatus}
              AND ((#{expectedUpdatedAt} IS NULL AND updated_at IS NULL) OR updated_at = #{expectedUpdatedAt})
            """)
    int claimProcessing(@Param("id") Long id,
                        @Param("businessType") String businessType,
                        @Param("requestMethod") String requestMethod,
                        @Param("requestUrl") String requestUrl,
                        @Param("requestParams") String requestParams,
                        @Param("businessId") Long businessId,
                        @Param("updatedAt") LocalDateTime updatedAt,
                        @Param("expectedStatus") String expectedStatus,
                        @Param("expectedUpdatedAt") LocalDateTime expectedUpdatedAt);

    /**
     * Marks a request-history row FAILED only while it has not reached the terminal SUCCESS state.
     */
    @Update("""
            UPDATE sys_request_history
            SET business_status = 'FAILED',
                request_params = #{requestParams},
                updated_at = #{updatedAt}
            WHERE id = #{id}
              AND deleted_at IS NULL
              AND (business_status IS NULL OR business_status <> 'SUCCESS')
            """)
    int markFailedIfNotSuccess(@Param("id") Long id,
                               @Param("requestParams") String requestParams,
                               @Param("updatedAt") LocalDateTime updatedAt);
}
