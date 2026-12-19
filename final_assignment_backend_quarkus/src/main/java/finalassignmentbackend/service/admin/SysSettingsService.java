package finalassignmentbackend.service.admin;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.entity.SysSettings;
import finalassignmentbackend.mapper.SysSettingsMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.time.LocalDateTime;
import java.util.List;

@ApplicationScoped
@RegisterForReflection
public class SysSettingsService {

    @Inject
    SysSettingsMapper sysSettingsMapper;

    @Transactional

    public SysSettings createSysSettings(SysSettings settings) {
        validateSettings(settings);
        sysSettingsMapper.insert(settings);
        return settings;
    }

    @Transactional

    public SysSettings updateSysSettings(SysSettings settings) {
        validateSettingsId(settings);
        int rows = sysSettingsMapper.updateById(settings);
        if (rows == 0) {
            throw new IllegalStateException("Settings not found: " + settings.getSettingId());
        }
        return settings;
    }

    @Transactional

    public void deleteSysSettings(Integer settingId) {
        requirePositive(settingId);
        int rows = sysSettingsMapper.deleteById(settingId);
        if (rows == 0) {
            throw new IllegalStateException("Settings not found: " + settingId);
        }
    }

    public SysSettings findById(Integer settingId) {
        requirePositive(settingId);
        return sysSettingsMapper.selectById(settingId);
    }

    public List<SysSettings> findAll() {
        return sysSettingsMapper.selectList(null);
    }

    public SysSettings findByKey(String settingKey) {
        if (isBlank(settingKey)) {
            return null;
        }
        QueryWrapper<SysSettings> wrapper = new QueryWrapper<>();
        wrapper.eq("setting_key", settingKey);
        return sysSettingsMapper.selectOne(wrapper);
    }

    public List<SysSettings> findByCategory(String category, int page, int size) {
        if (isBlank(category)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysSettings> wrapper = new QueryWrapper<>();
        wrapper.eq("category", category)
                .orderByAsc("sort_order");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysSettings> searchBySettingKeyPrefix(String settingKey, int page, int size) {
        if (isBlank(settingKey)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysSettings> wrapper = new QueryWrapper<>();
        wrapper.likeRight("setting_key", settingKey)
                .orderByAsc("sort_order");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysSettings> searchBySettingKeyFuzzy(String settingKey, int page, int size) {
        if (isBlank(settingKey)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysSettings> wrapper = new QueryWrapper<>();
        wrapper.like("setting_key", settingKey)
                .orderByAsc("sort_order");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysSettings> searchBySettingType(String settingType, int page, int size) {
        if (isBlank(settingType)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysSettings> wrapper = new QueryWrapper<>();
        wrapper.eq("setting_type", settingType)
                .orderByAsc("sort_order");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysSettings> searchByIsEditable(boolean isEditable, int page, int size) {
        validatePagination(page, size);
        QueryWrapper<SysSettings> wrapper = new QueryWrapper<>();
        wrapper.eq("is_editable", isEditable ? 1 : 0)
                .orderByAsc("sort_order");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysSettings> searchByIsEncrypted(boolean isEncrypted, int page, int size) {
        validatePagination(page, size);
        QueryWrapper<SysSettings> wrapper = new QueryWrapper<>();
        wrapper.eq("is_encrypted", isEncrypted ? 1 : 0)
                .orderByAsc("sort_order");
        return fetchFromDatabase(wrapper, page, size);
    }

    private List<SysSettings> fetchFromDatabase(QueryWrapper<SysSettings> wrapper, int page, int size) {
        Page<SysSettings> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        sysSettingsMapper.selectPage(mpPage, wrapper);
        return mpPage.getRecords();
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    private void validateSettings(SysSettings settings) {
        if (settings == null) {
            throw new IllegalArgumentException("SysSettings must not be null");
        }
        if (isBlank(settings.getSettingKey())) {
            throw new IllegalArgumentException("Setting key must not be blank");
        }
        if (settings.getSettingValue() == null) {
            throw new IllegalArgumentException("Setting value must not be null");
        }
        if (settings.getCreatedAt() == null) {
            settings.setCreatedAt(LocalDateTime.now());
        }
        if (settings.getUpdatedAt() == null) {
            settings.setUpdatedAt(LocalDateTime.now());
        }
    }

    private void validateSettingsId(SysSettings settings) {
        validateSettings(settings);
        requirePositive(settings.getSettingId());
    }

    private void requirePositive(Number number) {
        if (number == null || number.longValue() <= 0) {
            throw new IllegalArgumentException("Setting ID must be greater than zero");
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
