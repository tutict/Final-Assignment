package com.tutict.finalassignmentbackend.mapper.offense;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.tutict.finalassignmentbackend.entity.offense.FineRecord;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

@Mapper
public interface FineRecordMapper extends BaseMapper<FineRecord> {
    @Select("SELECT * FROM fine_record WHERE fine_id = #{fineId} AND deleted_at IS NULL FOR UPDATE")
    FineRecord selectForReconciliation(@Param("fineId") Long fineId);
}
