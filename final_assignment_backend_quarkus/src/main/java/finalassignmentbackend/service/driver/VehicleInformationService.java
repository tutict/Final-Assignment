package finalassignmentbackend.service.driver;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.config.websocket.WsAction;
import finalassignmentbackend.entity.VehicleInformation;
import finalassignmentbackend.mapper.VehicleInformationMapper;
import finalassignmentbackend.mapper.DriverVehicleMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

@ApplicationScoped
@RegisterForReflection
public class VehicleInformationService {

    @Inject
    VehicleInformationMapper vehicleInformationMapper;

    @Inject
    DriverVehicleMapper driverVehicleMapper;

    @Transactional

    public VehicleInformation createVehicleInformation(VehicleInformation vehicleInformation) {
        validateVehicle(vehicleInformation);
        vehicleInformationMapper.insert(vehicleInformation);
        return vehicleInformation;
    }

    @Transactional

    public VehicleInformation updateVehicleInformation(VehicleInformation vehicleInformation) {
        validateVehicleId(vehicleInformation);
        int rows = vehicleInformationMapper.updateById(vehicleInformation);
        if (rows == 0) {
            throw new IllegalStateException("Vehicle not found: " + vehicleInformation.getVehicleId());
        }
        return vehicleInformation;
    }

    @Transactional

    @WsAction(service = "VehicleInformationService", action = "deleteVehicleInformation", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public void deleteVehicleInformation(Long vehicleId) {
        validateVehicleId(vehicleId);
        int rows = vehicleInformationMapper.deleteById(vehicleId);
        if (rows == 0) {
            throw new IllegalStateException("Vehicle not found: " + vehicleId);
        }
    }

    @Transactional

    @WsAction(service = "VehicleInformationService", action = "deleteVehicleInformationByLicensePlate", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public void deleteVehicleInformationByLicensePlate(String licensePlate) {
        validateInput(licensePlate, "Invalid license plate number");
        QueryWrapper<VehicleInformation> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("license_plate", licensePlate);
        vehicleInformationMapper.delete(queryWrapper);
    }

    @WsAction(service = "VehicleInformationService", action = "getVehicleInformationById", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public VehicleInformation getVehicleInformationById(Long vehicleId) {
        validateVehicleId(vehicleId);
        return vehicleInformationMapper.selectById(vehicleId);
    }

    @WsAction(service = "VehicleInformationService", action = "getAllVehicleInformation", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public List<VehicleInformation> getAllVehicleInformation() {
        return vehicleInformationMapper.selectList(null);
    }

    @WsAction(service = "VehicleInformationService", action = "getVehicleInformationByLicensePlate", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public VehicleInformation getVehicleInformationByLicensePlate(String licensePlate) {
        validateInput(licensePlate, "Invalid license plate number");
        QueryWrapper<VehicleInformation> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("license_plate", licensePlate);
        return vehicleInformationMapper.selectOne(queryWrapper);
    }

    @WsAction(service = "VehicleInformationService", action = "getVehicleInformationByIdCardNumber", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public List<VehicleInformation> getVehicleInformationByIdCardNumber(String idCardNumber) {
        validateInput(idCardNumber, "Invalid id card number");
        QueryWrapper<VehicleInformation> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("owner_id_card", idCardNumber);
        return vehicleInformationMapper.selectList(queryWrapper);
    }

    @WsAction(service = "VehicleInformationService", action = "getVehicleInformationByType", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public List<VehicleInformation> getVehicleInformationByType(String vehicleType) {
        validateInput(vehicleType, "Invalid vehicle type");
        QueryWrapper<VehicleInformation> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("vehicle_type", vehicleType);
        return vehicleInformationMapper.selectList(queryWrapper);
    }

    @WsAction(service = "VehicleInformationService", action = "getVehicleInformationByOwnerName", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public List<VehicleInformation> getVehicleInformationByOwnerName(String ownerName) {
        validateInput(ownerName, "Invalid owner name");
        QueryWrapper<VehicleInformation> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("owner_name", ownerName);
        return vehicleInformationMapper.selectList(queryWrapper);
    }

    @WsAction(service = "VehicleInformationService", action = "getVehicleInformationByStatus", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public List<VehicleInformation> getVehicleInformationByStatus(String status) {
        validateInput(status, "Invalid status");
        QueryWrapper<VehicleInformation> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("status", status);
        return vehicleInformationMapper.selectList(queryWrapper);
    }

    @WsAction(service = "VehicleInformationService", action = "searchVehicles", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public List<VehicleInformation> searchVehicles(String keywords, int page, int size) {
        if (isBlank(keywords)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<VehicleInformation> queryWrapper = new QueryWrapper<>();
        queryWrapper.like("license_plate", keywords)
                .or().like("owner_name", keywords)
                .or().like("owner_id_card", keywords)
                .orderByDesc("updated_at");
        return fetchFromDatabase(queryWrapper, page, size);
    }

    @WsAction(service = "VehicleInformationService", action = "getVehicleInformationByLicensePlateGlobally", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public List<String> getVehicleInformationByLicensePlateGlobally(String prefix, int size) {
        if (isBlank(prefix)) {
            return List.of();
        }
        QueryWrapper<VehicleInformation> queryWrapper = new QueryWrapper<>();
        queryWrapper.likeRight("license_plate", prefix)
                .last("LIMIT " + Math.max(size, 1));
        return vehicleInformationMapper.selectList(queryWrapper).stream()
                .map(VehicleInformation::getLicensePlate)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
    }

    @WsAction(service = "VehicleInformationService", action = "getLicensePlateAutocompleteSuggestions", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public List<String> getLicensePlateAutocompleteSuggestions(String prefix, int size, String idCard) {
        if (isBlank(prefix) || isBlank(idCard)) {
            return List.of();
        }
        QueryWrapper<VehicleInformation> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("owner_id_card", idCard)
                .likeRight("license_plate", prefix)
                .last("LIMIT " + Math.max(size, 1));
        return vehicleInformationMapper.selectList(queryWrapper).stream()
                .map(VehicleInformation::getLicensePlate)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
    }

    @WsAction(service = "VehicleInformationService", action = "getVehicleTypeAutocompleteSuggestions", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public List<String> getVehicleTypeAutocompleteSuggestions(String idCard, String prefix, int size) {
        if (isBlank(idCard) || isBlank(prefix)) {
            return List.of();
        }
        QueryWrapper<VehicleInformation> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("owner_id_card", idCard)
                .likeRight("vehicle_type", prefix)
                .last("LIMIT " + Math.max(size, 1));
        return vehicleInformationMapper.selectList(queryWrapper).stream()
                .map(VehicleInformation::getVehicleType)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
    }

    @WsAction(service = "VehicleInformationService", action = "getVehicleTypesByPrefixGlobally", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public List<String> getVehicleTypesByPrefixGlobally(String prefix, int size) {
        if (isBlank(prefix)) {
            return List.of();
        }
        QueryWrapper<VehicleInformation> queryWrapper = new QueryWrapper<>();
        queryWrapper.likeRight("vehicle_type", prefix)
                .last("LIMIT " + Math.max(size, 1));
        return vehicleInformationMapper.selectList(queryWrapper).stream()
                .map(VehicleInformation::getVehicleType)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
    }

    @WsAction(service = "VehicleInformationService", action = "isLicensePlateExists", roles = {"SUPER_ADMIN", "ADMIN", "TRAFFIC_POLICE"})
    public boolean isLicensePlateExists(String licensePlate) {
        validateInput(licensePlate, "Invalid license plate number");
        QueryWrapper<VehicleInformation> queryWrapper = new QueryWrapper<>();
        queryWrapper.eq("license_plate", licensePlate);
        return vehicleInformationMapper.selectCount(queryWrapper) > 0;
    }

    public List<VehicleInformation> getVehicleInformationByDriverId(Long driverId, int page, int size) {
        if (driverId == null || driverId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<finalassignmentbackend.entity.DriverVehicle> relationWrapper = new QueryWrapper<>();
        relationWrapper.eq("driver_id", driverId);
        List<Long> vehicleIds = driverVehicleMapper.selectList(relationWrapper).stream()
                .map(finalassignmentbackend.entity.DriverVehicle::getVehicleId)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
        if (vehicleIds.isEmpty()) {
            return List.of();
        }
        QueryWrapper<VehicleInformation> wrapper = new QueryWrapper<>();
        wrapper.in("vehicle_id", vehicleIds).orderByDesc("updated_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<String> suggestPlates(String prefix, int limit) {
        if (isBlank(prefix)) {
            return List.of();
        }
        QueryWrapper<VehicleInformation> queryWrapper = new QueryWrapper<>();
        queryWrapper.likeRight("license_plate", prefix)
                .last("LIMIT " + Math.max(limit, 1));
        return vehicleInformationMapper.selectList(queryWrapper).stream()
                .map(VehicleInformation::getLicensePlate)
                .filter(Objects::nonNull)
                .distinct()
                .collect(Collectors.toList());
    }

    private List<VehicleInformation> fetchFromDatabase(QueryWrapper<VehicleInformation> wrapper, int page, int size) {
        Page<VehicleInformation> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        vehicleInformationMapper.selectPage(mpPage, wrapper);
        return mpPage.getRecords();
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    private void validateVehicle(VehicleInformation vehicleInformation) {
        if (vehicleInformation == null) {
            throw new IllegalArgumentException("Vehicle information must not be null");
        }
        if (isBlank(vehicleInformation.getLicensePlate())) {
            throw new IllegalArgumentException("License plate must not be blank");
        }
    }

    private void validateVehicleId(VehicleInformation vehicleInformation) {
        validateVehicle(vehicleInformation);
        validateVehicleId(vehicleInformation.getVehicleId());
    }

    private void validateVehicleId(Long vehicleId) {
        if (vehicleId == null || vehicleId <= 0) {
            throw new IllegalArgumentException("Invalid vehicle ID: " + vehicleId);
        }
    }

    private void validateInput(String input, String errorMessage) {
        if (input == null || input.trim().isEmpty()) {
            throw new IllegalArgumentException(errorMessage);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
