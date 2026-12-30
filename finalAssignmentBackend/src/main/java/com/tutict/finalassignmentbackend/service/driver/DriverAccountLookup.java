package com.tutict.finalassignmentbackend.service.driver;

import com.tutict.finalassignmentbackend.mapper.driver.DriverInformationMapper;
import com.tutict.finalassignmentbackend.mapper.admin.SysUserMapper;
import org.springframework.stereotype.Component;

/** Resolve a private event recipient from persisted driver/account linkage. */
@Component
public class DriverAccountLookup {
    private final DriverInformationMapper drivers;
    private final SysUserMapper users;
    public DriverAccountLookup(DriverInformationMapper drivers, SysUserMapper users) {
        this.drivers = drivers; this.users = users;
    }
    public String username(Long driverId) {
        if (driverId == null) return null;
        var driver = drivers.selectById(driverId);
        if (driver == null || driver.getAuthUserId() == null) return null;
        var user = users.selectById(driver.getAuthUserId());
        return user == null ? null : user.getUsername();
    }
}
