package finalassignmentbackend.service.driver;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import finalassignmentbackend.entity.DriverVehicle;
import finalassignmentbackend.mapper.DriverVehicleMapper;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;
import jakarta.transaction.Transactional;

import java.util.List;

@ApplicationScoped
@RegisterForReflection
public class DriverVehicleService {

    @Inject
    DriverVehicleMapper driverVehicleMapper;

    @Transactional

    public DriverVehicle createBinding(DriverVehicle relation) {
        validateRelation(relation);
        driverVehicleMapper.insert(relation);
        return relation;
    }

    @Transactional

    public DriverVehicle updateBinding(DriverVehicle relation) {
        validateRelationId(relation);
        int rows = driverVehicleMapper.updateById(relation);
        if (rows == 0) {
            throw new IllegalStateException("DriverVehicle binding not found: " + relation.getId());
        }
        return relation;
    }

    @Transactional

    public void deleteBinding(Long bindingId) {
        validateRelationId(bindingId);
        int rows = driverVehicleMapper.deleteById(bindingId);
        if (rows == 0) {
            throw new IllegalStateException("DriverVehicle binding not found: " + bindingId);
        }
    }

    public DriverVehicle findById(Long bindingId) {
        validateRelationId(bindingId);
        return driverVehicleMapper.selectById(bindingId);
    }

    public List<DriverVehicle> findAll() {
        return driverVehicleMapper.selectList(null);
    }

    public List<DriverVehicle> findByVehicleId(Long vehicleId, int page, int size) {
        if (vehicleId == null || vehicleId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<DriverVehicle> wrapper = new QueryWrapper<>();
        wrapper.eq("vehicle_id", vehicleId)
                .orderByDesc("created_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<DriverVehicle> findByDriverId(Long driverId, int page, int size) {
        if (driverId == null || driverId <= 0) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<DriverVehicle> wrapper = new QueryWrapper<>();
        wrapper.eq("driver_id", driverId)
                .orderByDesc("created_at");
        return fetchFromDatabase(wrapper, page, size);
    }

    public List<DriverVehicle> findPrimaryBinding(Long driverId) {
        if (driverId == null || driverId <= 0) {
            return List.of();
        }
        QueryWrapper<DriverVehicle> wrapper = new QueryWrapper<>();
        wrapper.eq("driver_id", driverId)
                .eq("is_primary", 1);
        return driverVehicleMapper.selectList(wrapper);
    }

    public List<DriverVehicle> searchByRelationship(String relationship, int page, int size) {
        if (isBlank(relationship)) {
            return List.of();
        }
        validatePagination(page, size);
        QueryWrapper<DriverVehicle> wrapper = new QueryWrapper<>();
        wrapper.eq("relationship", relationship);
        return fetchFromDatabase(wrapper, page, size);
    }

    private List<DriverVehicle> fetchFromDatabase(QueryWrapper<DriverVehicle> wrapper, int page, int size) {
        Page<DriverVehicle> mpPage = new Page<>(Math.max(page, 1), Math.max(size, 1));
        driverVehicleMapper.selectPage(mpPage, wrapper);
        return mpPage.getRecords();
    }

    private void validatePagination(int page, int size) {
        if (page < 1 || size < 1) {
            throw new IllegalArgumentException("Page must be >= 1 and size must be >= 1");
        }
    }

    private void validateRelation(DriverVehicle relation) {
        if (relation == null) {
            throw new IllegalArgumentException("DriverVehicle relation must not be null");
        }
        if (relation.getDriverId() == null || relation.getDriverId() <= 0) {
            throw new IllegalArgumentException("Driver ID must be greater than zero");
        }
        if (relation.getVehicleId() == null || relation.getVehicleId() <= 0) {
            throw new IllegalArgumentException("Vehicle ID must be greater than zero");
        }
    }

    private void validateRelationId(DriverVehicle relation) {
        validateRelation(relation);
        validateRelationId(relation.getId());
    }

    private void validateRelationId(Long bindingId) {
        if (bindingId == null || bindingId <= 0) {
            throw new IllegalArgumentException("Invalid binding ID: " + bindingId);
        }
    }

    private boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

}
