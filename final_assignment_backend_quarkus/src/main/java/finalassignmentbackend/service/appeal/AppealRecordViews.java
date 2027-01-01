package finalassignmentbackend.service.appeal;

import finalassignmentbackend.entity.AppealRecord;
import finalassignmentbackend.mapper.*;
import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

/** Display enrichment only; command decisions continue to use persisted records. */
@ApplicationScoped
public class AppealRecordViews {
    @Inject OffenseRecordMapper offenses;
    @Inject DriverInformationMapper drivers;
    @Inject VehicleInformationMapper vehicles;
    @Inject OffenseTypeDictMapper types;
    public AppealRecord enrich(AppealRecord record) {
        if(record==null)return null;
        var offense=offenses.selectById(record.getOffenseId());
        if(offense==null)return record;
        record.setOffenseNumber(offense.getOffenseNumber());record.setOffenseCode(offense.getOffenseCode());
        record.setOffenseLocation(offense.getOffenseLocation());record.setOffenseTime(offense.getOffenseTime());
        var type=types.selectOne(new com.baomidou.mybatisplus.core.conditions.query.QueryWrapper<finalassignmentbackend.entity.OffenseTypeDict>().eq("offense_code",offense.getOffenseCode()));
        if(type!=null)record.setOffenseType(type.getOffenseName());
        var driver=offense.getDriverId()==null?null:drivers.selectById(offense.getDriverId());
        if(driver!=null){record.setDriverName(driver.getName());record.setDriverLicenseNumber(driver.getDriverLicenseNumber());record.setDriverIdCardNumber(driver.getIdCardNumber());}
        var vehicle=offense.getVehicleId()==null?null:vehicles.selectById(offense.getVehicleId());
        if(vehicle!=null){record.setLicensePlate(vehicle.getLicensePlate());record.setVehicleType(vehicle.getVehicleType());}
        return record;
    }
}
