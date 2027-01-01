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

    @Inject finalassignmentbackend.mapper.SysUserMapper sysUserMapper;

    @Transactional
    public DriverInformation findOrCreateLinkedDriver(finalassignmentbackend.entity.SysUser user) {
        DriverInformation existing=findByAuthUserId(user.getUserId());
        if(existing!=null)return existing;
        DriverInformation driver=new DriverInformation();
        driver.setAuthUserId(user.getUserId());
        driver.setName(isBlank(user.getRealName())?user.getUsername():user.getRealName());
        driver.setIdCardNumber(user.getIdCardNumber());driver.setContactNumber(user.getContactNumber());driver.setEmail(user.getEmail());
        driver.setCurrentPoints(12);driver.setTotalDeductedPoints(0);driver.setStatus("Active");
        driverInformationMapper.insert(driver);
        return driver;
    }

    @Transactional

    public DriverInformation createDriver(DriverInformation driverInformation) {
        validateDriver(driverInformation);
        driverInformationMapper.insert(driverInformation);
        return driverInformation;
    }

    @Transactional

    public DriverInformation updateDriver(DriverInformation driverInformation) {
        return mergeDriver(driverInformation, null);
    }

    /** The authenticated owner may edit personal fields, never account links or licence state. */
    @Transactional
    public DriverInformation updateOwnDriver(DriverInformation patch, String username) {
        if(username==null || patch==null)throw new jakarta.ws.rs.ForbiddenException("Driver ownership is required");
        var user=sysUserMapper.selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<finalassignmentbackend.entity.SysUser>().eq("username",username));
        if(user==null)throw new jakarta.ws.rs.ForbiddenException("Driver ownership is required");
        DriverInformation locked=driverInformationMapper.selectForUpdate(patch.getDriverId());
        if(locked==null || !user.getUserId().equals(locked.getAuthUserId()))throw new jakarta.ws.rs.ForbiddenException("Driver ownership changed");
        return mergeDriver(patch, patch.getDriverId());
    }

    private DriverInformation mergeDriver(DriverInformation patch, Long ownerDriverId) {
        if(patch==null)throw new IllegalArgumentException("Driver patch is required");
        validateDriverId(patch.getDriverId());
        DriverInformation current=driverInformationMapper.selectForUpdate(patch.getDriverId());
        if(current==null)throw new jakarta.ws.rs.NotFoundException("Driver not found");
        var update=new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<DriverInformation>().eq("driver_id",current.getDriverId());
        if (patch.getName()!=null) { current.setName(patch.getName()); update.set("name",patch.getName()); }
        if (patch.getIdCardNumber()!=null) { current.setIdCardNumber(patch.getIdCardNumber()); update.set("id_card_number",patch.getIdCardNumber()); }
        if (patch.getGender()!=null) { current.setGender(patch.getGender()); update.set("gender",patch.getGender()); }
        if (patch.getBirthdate()!=null) { current.setBirthdate(patch.getBirthdate()); update.set("birthdate",patch.getBirthdate()); }
        if (patch.getContactNumber()!=null) { current.setContactNumber(patch.getContactNumber()); update.set("contact_number",patch.getContactNumber()); }
        if (patch.getEmail()!=null) { current.setEmail(patch.getEmail()); update.set("email",patch.getEmail()); }
        if (patch.getAddress()!=null) { current.setAddress(patch.getAddress()); update.set("address",patch.getAddress()); }
        if (patch.getRemarks()!=null) { current.setRemarks(patch.getRemarks()); update.set("remarks",patch.getRemarks()); }
        if(ownerDriverId==null) {
        if (patch.getAuthUserId()!=null) { current.setAuthUserId(patch.getAuthUserId()); update.set("auth_user_id",patch.getAuthUserId()); }
        if (patch.getDriverLicenseNumber()!=null) { current.setDriverLicenseNumber(patch.getDriverLicenseNumber()); update.set("driver_license_number",patch.getDriverLicenseNumber()); }
        if (patch.getLicenseType()!=null) { current.setLicenseType(patch.getLicenseType()); update.set("license_type",patch.getLicenseType()); }
        if (patch.getFirstLicenseDate()!=null) { current.setFirstLicenseDate(patch.getFirstLicenseDate()); update.set("first_license_date",patch.getFirstLicenseDate()); }
        if (patch.getIssueDate()!=null) { current.setIssueDate(patch.getIssueDate()); update.set("issue_date",patch.getIssueDate()); }
        if (patch.getExpiryDate()!=null) { current.setExpiryDate(patch.getExpiryDate()); update.set("expiry_date",patch.getExpiryDate()); }
        if (patch.getIssuingAuthority()!=null) { current.setIssuingAuthority(patch.getIssuingAuthority()); update.set("issuing_authority",patch.getIssuingAuthority()); }
        if (patch.getCurrentPoints()!=null) { current.setCurrentPoints(patch.getCurrentPoints()); update.set("current_points",patch.getCurrentPoints()); }
        if (patch.getTotalDeductedPoints()!=null) { current.setTotalDeductedPoints(patch.getTotalDeductedPoints()); update.set("total_deducted_points",patch.getTotalDeductedPoints()); }
        if (patch.getStatus()!=null) { current.setStatus(patch.getStatus()); update.set("status",patch.getStatus()); }
        }
        if(isBlank(current.getName()))throw new IllegalArgumentException("Driver name must not be blank");
        update.set("updated_at",java.time.LocalDateTime.now());
        driverInformationMapper.update(null,update);
        if(current.getAuthUserId()!=null) {
            var userUpdate=new com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper<finalassignmentbackend.entity.SysUser>().eq("user_id",current.getAuthUserId());
            userUpdate.set(patch.getName()!=null,"real_name",current.getName())
                    .set(patch.getIdCardNumber()!=null,"id_card_number",current.getIdCardNumber())
                    .set(patch.getContactNumber()!=null && !patch.getContactNumber().contains("*"),"contact_number",current.getContactNumber())
                    .set(patch.getEmail()!=null,"email",current.getEmail());
            if(patch.getName()!=null || patch.getIdCardNumber()!=null || patch.getContactNumber()!=null || patch.getEmail()!=null) {
                userUpdate.set("updated_at",java.time.LocalDateTime.now());
                sysUserMapper.update(null,userUpdate);
            }
        }
        return driverInformationMapper.selectById(current.getDriverId());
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
