package finalassignmentbackend.service.driver;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.config.websocket.WsAction;
import finalassignmentbackend.entity.DriverInformation;
import finalassignmentbackend.mapper.DriverInformationMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.List;

@ApplicationScoped
@RegisterForReflection
public class DriverInformationService {

    @Inject
    DriverInformationMapper driverInformationMapper;

    @Transactional

    public DriverInformation createDriver(DriverInformation driverInformation) {
        validateDriver(driverInformation);
        driverInformationMapper.insert(driverInformation);
        return driverInformation;
    }

    @Transactional

    public DriverInformation updateDriver(DriverInformation driverInformation) {
        validateDriverId(driverInformation);
        int rows = driverInformationMapper.updateById(driverInformation);
        if (rows == 0) {
            throw new IllegalStateException("Driver not found: " + driverInformation.getDriverId());
        }
        return driverInformation;
    }

    @Transactional

    @WsAction(service = "DriverInformationService", action = "deleteDriver", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public void deleteDriver(Long driverId) {
        validateDriverId(driverId);
        int rows = driverInformationMapper.deleteById(driverId);
        if (rows == 0) {
            throw new IllegalStateException("Driver not found: " + driverId);
        }
    }

    @WsAction(service = "DriverInformationService", action = "getDriverById", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public DriverInformation getDriverById(Long driverId) {
        validateDriverId(driverId);
        return driverInformationMapper.selectById(driverId);
    }

    @WsAction(service = "DriverInformationService", action = "getAllDrivers", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public List<DriverInformation> getAllDrivers() {
        return driverInformationMapper.selectList(null);
    }

    public DriverInformation findByAuthUserId(Long authUserId) {
        if (authUserId == null || authUserId <= 0) {
            return null;
        }
        QueryWrapper<DriverInformation> wrapper = new QueryWrapper<>();
        wrapper.eq("auth_user_id", authUserId).last("LIMIT 1");
        return driverInformationMapper.selectOne(wrapper);
    }

    public List<DriverInformation> searchByIdCardNumber(String keywords, int page, int size) {
        if (isBlank(keywords)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<DriverInformation> wrapper = new QueryWrapper<>();
        wrapper.likeRight("id_card_number", keywords)
                .orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<DriverInformation> searchByDriverLicenseNumber(String keywords, int page, int size) {
        if (isBlank(keywords)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<DriverInformation> wrapper = new QueryWrapper<>();
        wrapper.likeRight("driver_license_number", keywords)
                .orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<DriverInformation> searchByName(String keywords, int page, int size) {
        if (isBlank(keywords)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<DriverInformation> wrapper = new QueryWrapper<>();
        wrapper.like("name", keywords)
                .orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<DriverInformation> searchDrivers(String keywords, int page, int size) {
        if (isBlank(keywords)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<DriverInformation> wrapper = new QueryWrapper<>();
        wrapper.like("name", keywords)
                .or().likeRight("id_card_number", keywords)
                .or().likeRight("driver_license_number", keywords)
                .orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    private List<DriverInformation> fetchFromDatabase(QueryWrapper<DriverInformation> wrapper, int page, int size) {
        Page<DriverInformation> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        driverInformationMapper.selectPage(mpPage, wrapper);
        return mpPage.getRecords();
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    private void validateDriver(DriverInformation driverInformation) {
        if (driverInformation == null) {
            throw new IllegalArgumentException("Driver information must not be null");
        }
        if (isBlank(driverInformation.getName())) {
            throw new IllegalArgumentException("Driver name must not be blank");
        }
        if (isBlank(driverInformation.getIdCardNumber())) {
            throw new IllegalArgumentException("Driver id card must not be blank");
        }
    }

    private void validateDriverId(DriverInformation driverInformation) {
        validateDriver(driverInformation);
        validateDriverId(driverInformation.getDriverId());
    }

    private void validateDriverId(Long driverId) {
        if (driverId == null || driverId <= 0) {
            throw new IllegalArgumentException("Invalid driver ID: " + driverId);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
