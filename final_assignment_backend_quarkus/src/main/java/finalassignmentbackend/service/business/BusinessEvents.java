package finalassignmentbackend.service.business;

import finalassignmentbackend.mapper.DriverInformationMapper;
import finalassignmentbackend.mapper.SysUserMapper;
import finalassignmentbackend.offense.governance.AfterCommitBoundary;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.enterprise.event.Event;
import jakarta.inject.Inject;
import java.util.Map;
import java.util.logging.*;

/** One scheduling owner for process-local best-effort effects after a committed use case. */
@ApplicationScoped
public class BusinessEvents {
    @Inject DriverInformationMapper drivers;
    @Inject SysUserMapper users;
    @Inject AfterCommitBoundary commits;
    @Inject Event<BusinessNotification> notifications;
    private static final Logger LOG=Logger.getLogger(BusinessEvents.class.getName());

    public void forDriver(Long driverId,Map<String,Object> payload) {
        if(driverId==null)return;
        var driver=drivers.selectById(driverId);
        var user=driver==null || driver.getAuthUserId()==null?null:users.selectById(driver.getAuthUserId());
        if(user==null || user.getUsername()==null || user.getUsername().isBlank())return;
        BusinessNotification event=new BusinessNotification(user.getUsername(),payload);
        commits.afterCommit(()->{
            try {notifications.fire(event);}
            catch(RuntimeException failure){LOG.log(Level.WARNING,"Committed business notification delivery failed",failure);}
        });
    }
}
