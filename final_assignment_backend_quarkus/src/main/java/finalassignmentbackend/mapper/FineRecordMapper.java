package finalassignmentbackend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import finalassignmentbackend.entity.FineRecord;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface FineRecordMapper extends BaseMapper<FineRecord> {
    default FineRecord selectForUpdate(Long id) {
        return selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<FineRecord>()
                .eq("fine_id",id).last("FOR UPDATE"));
    }
}


