package finalassignmentbackend.service.admin;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.entity.SysUser;
import finalassignmentbackend.mapper.SysUserMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;
import org.mindrot.jbcrypt.BCrypt;

import java.time.LocalDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

@ApplicationScoped
@RegisterForReflection
public class SysUserService {

    private static final Logger log = Logger.getLogger(SysUserService.class.getName());

    @Inject
    SysUserMapper sysUserMapper;

    @Transactional

    public SysUser createSysUser(SysUser user) {
        validateUser(user);
        user.setPassword(BCrypt.hashpw(finalassignmentbackend.security.PasswordRules.requireNew(user.getPassword()), BCrypt.gensalt()));
        user.setSalt(null);
        sysUserMapper.insert(user);
        return user;
    }

    /** Registration has already encoded a validated raw credential. */
    @Transactional
    public SysUser createRegisteredUser(SysUser user) {
        validateUser(user);
        sysUserMapper.insert(user);
        return user;
    }

    @Transactional

    public SysUser updateSysUser(SysUser user) {
        if (user == null) throw new IllegalArgumentException("User patch is required");
        if(user.getUsername()!=null && user.getUsername().isBlank())throw new IllegalArgumentException("Username must not be blank");
        validateUserId(user.getUserId());
        if (sysUserMapper.selectById(user.getUserId()) == null) throw new jakarta.ws.rs.NotFoundException("User not found");
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<SysUser>().eq("user_id", user.getUserId());
        update.set(user.getUsername()!=null,"username",user.getUsername())
                .set(user.getRealName()!=null,"real_name",user.getRealName())
                .set(user.getIdCardNumber()!=null,"id_card_number",user.getIdCardNumber())
                .set(user.getGender()!=null,"gender",user.getGender())
                .set(isUsableContactNumber(user.getContactNumber()),"contact_number",user.getContactNumber())
                .set(user.getEmail()!=null,"email",user.getEmail())
                .set(user.getDepartment()!=null,"department",user.getDepartment())
                .set(user.getPosition()!=null,"position",user.getPosition())
                .set(user.getEmployeeNumber()!=null,"employee_number",user.getEmployeeNumber())
                .set(user.getStatus()!=null,"status",user.getStatus())
                .set(user.getAccountExpiryDate()!=null,"account_expiry_date",user.getAccountExpiryDate())
                .set(user.getRemarks()!=null,"remarks",user.getRemarks()).set("updated_at",LocalDateTime.now());
        if (user.getPassword()!=null && !user.getPassword().isEmpty()) {
            update.set("password",BCrypt.hashpw(finalassignmentbackend.security.PasswordRules.requireNew(user.getPassword()),BCrypt.gensalt()))
                    .set("salt",null).set("password_update_time",LocalDateTime.now());
        }
        sysUserMapper.update(null,update);
        return sysUserMapper.selectById(user.getUserId());
    }

    @Transactional

    public SysUser updateOwnProfile(String username, SysUser patch) {
        SysUser existing = requireByUsername(username);
        if (patch != null) {
            if (!isBlank(patch.getRealName())) {
                existing.setRealName(patch.getRealName().trim());
            }
            if (!isBlank(patch.getEmail())) {
                existing.setEmail(patch.getEmail().trim());
            }
            if (isUsableContactNumber(patch.getContactNumber())) {
                existing.setContactNumber(patch.getContactNumber().trim());
            }
            if (!isBlank(patch.getGender())) {
                existing.setGender(patch.getGender().trim());
            }
            if (patch.getRemarks() != null && !patch.getRemarks().isBlank()) {
                existing.setRemarks(patch.getRemarks());
            }
        }
        var update = new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<SysUser>().eq("user_id",existing.getUserId());
        update.set(patch!=null && !isBlank(patch.getRealName()),"real_name",existing.getRealName())
                .set(patch!=null && !isBlank(patch.getEmail()),"email",existing.getEmail())
                .set(patch!=null && isUsableContactNumber(patch.getContactNumber()),"contact_number",existing.getContactNumber())
                .set(patch!=null && !isBlank(patch.getGender()),"gender",existing.getGender())
                .set(patch!=null && !isBlank(patch.getRemarks()),"remarks",existing.getRemarks())
                .set("updated_at",LocalDateTime.now());
        sysUserMapper.update(null,update);
        return sysUserMapper.selectById(existing.getUserId());
    }

    @Transactional

    public void updateOwnPassword(String username, String rawPassword) {
        String password = finalassignmentbackend.security.PasswordRules.requireNew(rawPassword);
        SysUser existing = requireByUsername(username);
        sysUserMapper.update(null,new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<SysUser>()
                .eq("user_id",existing.getUserId()).set("password",BCrypt.hashpw(password,BCrypt.gensalt()))
                .set("salt",null).set("password_update_time",LocalDateTime.now()).set("updated_at",LocalDateTime.now()));
    }

    private SysUser requireByUsername(String username) {
        if (isBlank(username)) {
            throw new IllegalArgumentException("用户不存在");
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.eq("username", username.trim());
        SysUser existing = sysUserMapper.selectOne(wrapper);
        if (existing == null) {
            throw new IllegalArgumentException("用户不存在");
        }
        return existing;
    }

    private boolean isUsableContactNumber(String value) {
        return !isBlank(value) && !value.contains("*");
    }

    @Transactional

    public void deleteSysUser(Long userId) {
        validateUserId(userId);
        int rows = sysUserMapper.deleteById(userId);
        if (rows == 0) {
            throw new IllegalStateException("User not found: " + userId);
        }
    }

    public SysUser findById(Long userId) {
        validateUserId(userId);
        return sysUserMapper.selectById(userId);
    }

    public List<SysUser> findAll() {
        return sysUserMapper.selectList(null);
    }

    public SysUser findByUsername(String username) {
        if (isBlank(username)) {
            return null;
        }
        return selectByUsername(username);
    }

    /**
     * 登录校验必须绕过 Redis 缓存：缓存的 SysUser 经 Jackson 序列化时会因 password 的
     * WRITE_ONLY 被剥离，回读后密码为空，导致所有登录都失败。
     */
    public SysUser findByUsernameForAuthentication(String username) {
        if (isBlank(username)) {
            return null;
        }
        return selectByUsername(username);
    }

    private SysUser selectByUsername(String username) {
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.eq("username", username);
        return sysUserMapper.selectOne(wrapper);
    }

    public List<SysUser> searchByUsernamePrefix(String username, int page, int size) {
        if (isBlank(username)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.likeRight("username", username);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysUser> searchByUsernameFuzzy(String username, int page, int size) {
        if (isBlank(username)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.like("username", username);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysUser> searchByRealNamePrefix(String realName, int page, int size) {
        if (isBlank(realName)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.likeRight("real_name", realName);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysUser> searchByRealNameFuzzy(String realName, int page, int size) {
        if (isBlank(realName)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.like("real_name", realName);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysUser> searchByIdCardNumber(String idCardNumber, int page, int size) {
        if (isBlank(idCardNumber)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.likeRight("id_card_number", idCardNumber);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysUser> searchByContactNumber(String contactNumber, int page, int size) {
        if (isBlank(contactNumber)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.likeRight("contact_number", contactNumber);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysUser> findByStatus(String status, int page, int size) {
        if (isBlank(status)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.eq("status", status);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysUser> findByDepartment(String department, int page, int size) {
        if (isBlank(department)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.eq("department", department);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysUser> searchByDepartmentPrefix(String department, int page, int size) {
        if (isBlank(department)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.likeRight("department", department);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysUser> searchByEmployeeNumber(String employeeNumber, int page, int size) {
        if (isBlank(employeeNumber)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.eq("employee_number", employeeNumber);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysUser> searchByLastLoginTimeRange(String startTime, String endTime, int page, int size) {
        validatePagination(page, size);
        LocalDateTime start = parseDateTime(startTime, "startTime");
        LocalDateTime end = parseDateTime(endTime, "endTime");
        if (start == null || end == null) {
            return List.of();
        }
        QueryWrapper<SysUser> wrapper = new QueryWrapper<>();
        wrapper.between("last_login_time", start, end);
        return fetchFromDatabase(wrapper, page, size);
    }

    private List<SysUser> fetchFromDatabase(QueryWrapper<SysUser> wrapper, int page, int size) {
        Page<SysUser> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        sysUserMapper.selectPage(mpPage, wrapper);
        return mpPage.getRecords();
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    private LocalDateTime parseDateTime(String value, String fieldName) {
        if (isBlank(value)) {
            return null;
        }
        try {
            return LocalDateTime.parse(value);
        } catch (DateTimeParseException ex) {
            log.log(Level.WARNING, "Failed to parse " + fieldName + ": " + value, ex);
            return null;
        }
    }

    private void validateUser(SysUser user) {
        if (user == null) {
            throw new IllegalArgumentException("SysUser must not be null");
        }
        if (isBlank(user.getUsername())) {
            throw new IllegalArgumentException("Username must not be blank");
        }
        if (isBlank(user.getPassword())) {
            throw new IllegalArgumentException("Password must not be blank");
        }
        if (user.getCreatedAt() == null) {
            user.setCreatedAt(LocalDateTime.now());
        }
        if (user.getUpdatedAt() == null) {
            user.setUpdatedAt(LocalDateTime.now());
        }
        if (isBlank(user.getStatus())) {
            user.setStatus("Active");
        }
    }

    private void validateUserId(SysUser user) {
        validateUser(user);
        validateUserId(user.getUserId());
    }

    private void validateUserId(Long userId) {
        if (userId == null || userId <= 0) {
            throw new IllegalArgumentException("Invalid user ID: " + userId);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
