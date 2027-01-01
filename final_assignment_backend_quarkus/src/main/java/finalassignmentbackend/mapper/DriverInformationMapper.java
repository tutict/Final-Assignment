package finalassignmentbackend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import finalassignmentbackend.entity.DriverInformation;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface DriverInformationMapper extends BaseMapper<DriverInformation> {
    default DriverInformation selectForUpdate(Long id) {
        return selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<DriverInformation>()
                .eq("driver_id",id).last("FOR UPDATE"));
    }
}


