package finalassignmentbackend.service.admin;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.entity.SysRole;
import finalassignmentbackend.mapper.SysRoleMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@ApplicationScoped
@RegisterForReflection
public class SysRoleService {

    @Inject
    SysRoleMapper sysRoleMapper;

    @Transactional
    public SysRole requireDefaultUserRole() {
        sysRoleMapper.ensureDefaultUserRole();
        SysRole role=sysRoleMapper.currentDefaultUserRole();
        if(role==null)throw new IllegalStateException("Default USER role is unavailable");
        return role;
    }

    @Transactional

    public SysRole createSysRole(SysRole role) {
        validateRole(role);
        sysRoleMapper.insert(role);
        return role;
    }

    @Transactional

    public SysRole updateSysRole(SysRole role) {
        validateRoleId(role);
        int rows = sysRoleMapper.updateById(role);
        if (rows == 0) {
            throw new IllegalStateException("Role not found: " + role.getRoleId());
        }
        return role;
    }

    @Transactional

    public void deleteSysRole(Integer roleId) {
        requirePositive(roleId);
        int rows = sysRoleMapper.deleteById(roleId);
        if (rows == 0) {
            throw new IllegalStateException("Role not found: " + roleId);
        }
    }

    public SysRole findById(Integer roleId) {
        requirePositive(roleId);
        return sysRoleMapper.selectById(roleId);
    }

    public List<SysRole> findAll() {
        return sysRoleMapper.selectList(null);
    }

    public SysRole findByRoleCode(String roleCode) {
        if (isBlank(roleCode)) {
            return null;
        }
        QueryWrapper<SysRole> wrapper = new QueryWrapper<>();
        wrapper.eq("role_code", roleCode);
        return sysRoleMapper.selectOne(wrapper);
    }

    public List<SysRole> searchByRoleCodePrefix(String roleCode, int page, int size) {
        if (isBlank(roleCode)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRole> wrapper = new QueryWrapper<>();
        wrapper.likeRight("role_code", roleCode);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRole> searchByRoleCodeFuzzy(String roleCode, int page, int size) {
        if (isBlank(roleCode)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRole> wrapper = new QueryWrapper<>();
        wrapper.like("role_code", roleCode);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRole> searchByRoleNamePrefix(String roleName, int page, int size) {
        if (isBlank(roleName)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRole> wrapper = new QueryWrapper<>();
        wrapper.likeRight("role_name", roleName);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRole> searchByRoleNameFuzzy(String roleName, int page, int size) {
        if (isBlank(roleName)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRole> wrapper = new QueryWrapper<>();
        wrapper.like("role_name", roleName);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRole> searchByRoleType(String roleType, int page, int size) {
        if (isBlank(roleType)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRole> wrapper = new QueryWrapper<>();
        wrapper.eq("role_type", roleType);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRole> searchByDataScope(String dataScope, int page, int size) {
        if (isBlank(dataScope)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRole> wrapper = new QueryWrapper<>();
        wrapper.eq("data_scope", dataScope);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysRole> searchByStatus(String status, int page, int size) {
        if (isBlank(status)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysRole> wrapper = new QueryWrapper<>();
        wrapper.eq("status", status);
        return fetchFromDatabase(wrapper, page, size);
    }

    private List<SysRole> fetchFromDatabase(QueryWrapper<SysRole> wrapper, int page, int size) {
        Page<SysRole> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        sysRoleMapper.selectPage(mpPage, wrapper);
        return mpPage.getRecords();
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    private void validateRole(SysRole role) {
        if (role == null) {
            throw new IllegalArgumentException("SysRole must not be null");
        }
        if (isBlank(role.getRoleCode())) {
            throw new IllegalArgumentException("Role code must not be blank");
        }
        if (isBlank(role.getRoleName())) {
            throw new IllegalArgumentException("Role name must not be blank");
        }
        if (role.getCreatedAt() == null) {
            role.setCreatedAt(LocalDateTime.now());
        }
        if (role.getUpdatedAt() == null) {
            role.setUpdatedAt(LocalDateTime.now());
        }
        if (isBlank(role.getStatus())) {
            role.setStatus("Active");
        }
    }

    private void validateRoleId(SysRole role) {
        validateRole(role);
        requirePositive(role.getRoleId());
    }

    private void requirePositive(Number number) {
        if (number == null || number.longValue() <= 0) {
            throw new IllegalArgumentException("Role ID must be greater than zero");
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
