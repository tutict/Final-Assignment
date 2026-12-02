package finalassignmentbackend.service.admin;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.entity.SysUserRole;
import finalassignmentbackend.mapper.SysUserRoleMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.List;

@ApplicationScoped
@RegisterForReflection
public class SysUserRoleService {

    @Inject
    SysUserRoleMapper sysUserRoleMapper;

    @Transactional

    public SysUserRole createRelation(SysUserRole relation) {
        validateRelation(relation);
        sysUserRoleMapper.insert(relation);
        return relation;
    }

    @Transactional

    public SysUserRole updateRelation(SysUserRole relation) {
        validateRelationId(relation);
        int rows = sysUserRoleMapper.updateById(relation);
        if (rows == 0) {
            throw new IllegalStateException("SysUserRole relation not found: " + relation.getId());
        }
        return relation;
    }

    @Transactional

    public void deleteRelation(Long relationId) {
        validateRelationId(relationId);
        int rows = sysUserRoleMapper.deleteById(relationId);
        if (rows == 0) {
            throw new IllegalStateException("SysUserRole relation not found: " + relationId);
        }
    }

    public SysUserRole findById(Long relationId) {
        validateRelationId(relationId);
        return sysUserRoleMapper.selectById(relationId);
    }

    public List<SysUserRole> findAll(int page, int size) {
        validatePagination(page, size);
        Page<SysUserRole> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        sysUserRoleMapper.selectPage(mpPage, null);
        return mpPage.getRecords();
    }

    public List<SysUserRole> findAll() {
        return sysUserRoleMapper.selectList(null);
    }

    public List<SysUserRole> findByUserId(Long userId, int page, int size) {
        if (userId == null || userId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysUserRole> wrapper = new QueryWrapper<>();
        wrapper.eq("user_id", userId);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysUserRole> findByRoleId(Integer roleId, int page, int size) {
        if (roleId == null || roleId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysUserRole> wrapper = new QueryWrapper<>();
        wrapper.eq("role_id", roleId);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysUserRole> findByUserIdAndRoleId(Long userId, Integer roleId, int page, int size) {
        if (userId == null || userId <= 0 || roleId == null || roleId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysUserRole> wrapper = new QueryWrapper<>();
        wrapper.eq("user_id", userId).eq("role_id", roleId);
        return fetchFromDatabase(wrapper, page, size);
    }

    private List<SysUserRole> fetchFromDatabase(QueryWrapper<SysUserRole> wrapper, int page, int size) {
        Page<SysUserRole> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        sysUserRoleMapper.selectPage(mpPage, wrapper);
        return mpPage.getRecords();
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    private void validateRelation(SysUserRole relation) {
        if (relation == null) {
            throw new IllegalArgumentException("SysUserRole relation must not be null");
        }
        if (relation.getUserId() == null || relation.getUserId() <= 0) {
            throw new IllegalArgumentException("User ID must be greater than zero");
        }
        if (relation.getRoleId() == null || relation.getRoleId() <= 0) {
            throw new IllegalArgumentException("Role ID must be greater than zero");
        }
    }

    private void validateRelationId(SysUserRole relation) {
        validateRelation(relation);
        validateRelationId(relation.getId());
    }

    private void validateRelationId(Long relationId) {
        if (relationId == null || relationId <= 0) {
            throw new IllegalArgumentException("Invalid relation ID: " + relationId);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
