package finalassignmentbackend.service.admin;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.entity.SysRolePermission;
import finalassignmentbackend.mapper.SysRolePermissionMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.List;

@ApplicationScoped
@RegisterForReflection
public class SysRolePermissionService {

    @Inject
    SysRolePermissionMapper sysRolePermissionMapper;

    @Transactional

    public SysRolePermission createRelation(SysRolePermission relation) {
        validateRelation(relation);
        sysRolePermissionMapper.insert(relation);
        return relation;
    }

    @Transactional

    public SysRolePermission updateRelation(SysRolePermission relation) {
        validateRelationId(relation);
        int rows = sysRolePermissionMapper.updateById(relation);
        if (rows == 0) {
            throw new IllegalStateException("SysRolePermission relation not found: " + relation.getId());
        }
        return relation;
    }

    @Transactional

    public void deleteRelation(Long relationId) {
        validateRelationId(relationId);
        int rows = sysRolePermissionMapper.deleteById(relationId);
        if (rows == 0) {
            throw new IllegalStateException("SysRolePermission relation not found: " + relationId);
        }
    }

    public SysRolePermission findById(Long relationId) {
        validateRelationId(relationId);
        return sysRolePermissionMapper.selectById(relationId);
    }

    public List<SysRolePermission> findAll(int page, int size) {
        validatePagination(page, size);
        Page<SysRolePermission> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        sysRolePermissionMapper.selectPage(mpPage, null);
        return mpPage.getRecords();
    }

    public List<SysRolePermission> findByRoleId(Integer roleId, int page, int size) {
        if (roleId == null || roleId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRolePermission> wrapper = new QueryWrapper<>();
        wrapper.eq("role_id", roleId);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRolePermission> findByPermissionId(Integer permissionId, int page, int size) {
        if (permissionId == null || permissionId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRolePermission> wrapper = new QueryWrapper<>();
        wrapper.eq("permission_id", permissionId);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRolePermission> findByRoleIdAndPermissionId(Integer roleId, Integer permissionId, int page, int size) {
        if (roleId == null || roleId <= 0 || permissionId == null || permissionId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRolePermission> wrapper = new QueryWrapper<>();
        wrapper.eq("role_id", roleId).eq("permission_id", permissionId);
        return fetchFromDatabase(wrapper, page, size);
    }

    private List<SysRolePermission> fetchFromDatabase(QueryWrapper<SysRolePermission> wrapper, int page, int size) {
        Page<SysRolePermission> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        sysRolePermissionMapper.selectPage(mpPage, wrapper);
        return mpPage.getRecords();
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    private void validateRelation(SysRolePermission relation) {
        if (relation == null) {
            throw new IllegalArgumentException("SysRolePermission relation must not be null");
        }
        if (relation.getRoleId() == null || relation.getRoleId() <= 0) {
            throw new IllegalArgumentException("Role ID must be greater than zero");
        }
        if (relation.getPermissionId() == null || relation.getPermissionId() <= 0) {
            throw new IllegalArgumentException("Permission ID must be greater than zero");
        }
    }

    private void validateRelationId(SysRolePermission relation) {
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
