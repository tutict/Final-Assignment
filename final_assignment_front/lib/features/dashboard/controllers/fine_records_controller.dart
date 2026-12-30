import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/features/api/fine_information_controller_api.dart';
import 'package:final_assignment_front/features/model/fine_information.dart';

class FineRecordsSnapshot {
  const FineRecordsSnapshot(this.driverId,this.driverName,this.records);
  final int driverId;
  final String driverName;
  final List<FineInformation> records;
}

class FineRecordsController {
  FineRecordsController(this.profileService,this.api);
  final UserProfileService profileService;
  final FineInformationControllerApi api;
  Future<FineRecordsSnapshot> load() async {
    final profile=await profileService.getProfile();
    final driverId=profile.driverId;
    if(driverId==null) throw StateError('驾驶员资料尚未关联');
    final records=<FineInformation>[];
    final ids=<int>{};
    for(var page=1;page<=1000;page++) {
      final batch=await api.listFinesByDriver(driverId:driverId,page:page,size:100);
      for(final row in batch) {
        final id=row.fineId;
        if(id!=null&&!ids.add(id)) throw StateError('罚款分页重复，请重新加载');
        records.add(row);
      }
      if(batch.length<100) return FineRecordsSnapshot(driverId,profile.driverName??profile.displayName??profile.username,records);
    }
    throw StateError('罚款数据量较大，请联系管理员处理');
  }
}
