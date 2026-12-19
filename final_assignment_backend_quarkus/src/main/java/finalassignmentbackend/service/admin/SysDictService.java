package finalassignmentbackend.service.admin;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.entity.SysDict;
import finalassignmentbackend.mapper.SysDictMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.List;

@ApplicationScoped
@RegisterForReflection
public class SysDictService {

    @Inject
    SysDictMapper sysDictMapper;

    @Transactional

    public SysDict createSysDict(SysDict dict) {
        validateDict(dict);
        sysDictMapper.insert(dict);
        return dict;
    }

    @Transactional

    public SysDict updateSysDict(SysDict dict) {
        validateDictId(dict);
        int rows = sysDictMapper.updateById(dict);
        if (rows == 0) {
            throw new IllegalStateException("SysDict not found: " + dict.getDictId());
        }
        return dict;
    }

    @Transactional

    public void deleteSysDict(Integer dictId) {
        requirePositive(dictId);
        int rows = sysDictMapper.deleteById(dictId);
        if (rows == 0) {
            throw new IllegalStateException("SysDict not found: " + dictId);
        }
    }

    public SysDict findById(Integer dictId) {
        requirePositive(dictId);
        return sysDictMapper.selectById(dictId);
    }

    public List<SysDict> findAll() {
        return sysDictMapper.selectList(null);
    }

    public List<SysDict> searchByDictType(String dictType, int page, int size) {
        if (isBlank(dictType)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysDict> wrapper = new QueryWrapper<>();
        wrapper.eq("dict_type", dictType);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysDict> searchByDictCodePrefix(String dictCode, int page, int size) {
        if (isBlank(dictCode)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysDict> wrapper = new QueryWrapper<>();
        wrapper.likeRight("dict_code", dictCode);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysDict> searchByDictLabelPrefix(String dictLabel, int page, int size) {
        if (isBlank(dictLabel)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysDict> wrapper = new QueryWrapper<>();
        wrapper.likeRight("dict_label", dictLabel);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysDict> searchByDictLabelFuzzy(String dictLabel, int page, int size) {
        if (isBlank(dictLabel)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysDict> wrapper = new QueryWrapper<>();
        wrapper.like("dict_label", dictLabel);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysDict> findByParentId(Integer parentId, int page, int size) {
        if (parentId == null) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysDict> wrapper = new QueryWrapper<>();
        wrapper.eq("parent_id", parentId);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysDict> searchByIsDefault(boolean isDefault, int page, int size) {
        validatePagination(page, size);
        QueryWrapper<SysDict> wrapper = new QueryWrapper<>();
        wrapper.eq("is_default", isDefault ? 1 : 0);
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<SysDict> searchByStatus(String status, int page, int size) {
        if (isBlank(status)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<SysDict> wrapper = new QueryWrapper<>();
        wrapper.eq("status", status);
        return fetchFromDatabase(wrapper, page, size);
    }

    private List<SysDict> fetchFromDatabase(QueryWrapper<SysDict> wrapper, int page, int size) {
        Page<SysDict> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        sysDictMapper.selectPage(mpPage, wrapper);
        return mpPage.getRecords();
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    private void validateDict(SysDict dict) {
        if (dict == null) {
            throw new IllegalArgumentException("SysDict must not be null");
        }
        if (isBlank(dict.getDictType())) {
            throw new IllegalArgumentException("Dict type must not be blank");
        }
        if (isBlank(dict.getDictLabel())) {
            throw new IllegalArgumentException("Dict label must not be blank");
        }
    }

    private void validateDictId(SysDict dict) {
        validateDict(dict);
        requirePositive(dict.getDictId());
    }

    private void requirePositive(Number number) {
        if (number == null || number.longValue() <= 0) {
            throw new IllegalArgumentException("Dict ID must be greater than zero");
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
