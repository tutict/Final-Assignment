package finalassignmentbackend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import finalassignmentbackend.entity.SysRole;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface SysRoleMapper extends BaseMapper<SysRole> {
    @org.apache.ibatis.annotations.Insert("INSERT INTO sys_role(role_name,role_code,role_description,role_type,status,created_at) VALUES('USER','USER','AUTO_CREATED_BY_AUTH_WS','Custom','Active',CURRENT_TIMESTAMP) ON DUPLICATE KEY UPDATE role_id=role_id")
    void ensureDefaultUserRole();
    default SysRole currentDefaultUserRole() {
        return selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<SysRole>().eq("role_code","USER").last("FOR UPDATE"));
    }
}


