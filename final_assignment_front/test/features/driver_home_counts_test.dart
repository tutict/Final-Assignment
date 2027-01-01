import 'package:final_assignment_front/core/auth/user_profile.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/features/api/appeal_management_controller_api.dart';
import 'package:final_assignment_front/features/api/fine_information_controller_api.dart';
import 'package:final_assignment_front/features/api/progress_item_controller_api.dart';
import 'package:final_assignment_front/features/dashboard/views/user/widgets/driver_home_counts.dart';
import 'package:final_assignment_front/features/model/appeal_record.dart';
import 'package:final_assignment_front/features/model/fine_information.dart';
import 'package:final_assignment_front/features/model/progress_item.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:get/get.dart';
import 'package:shared_preferences/shared_preferences.dart';
class _ProfileService extends UserProfileService {
  bool unavailable = false;
  @override Future<UserProfile> getProfile() async {
    if (unavailable) throw StateError('profile unavailable');
    return const UserProfile(authUserId:1,username:'qa',driverId:7,roles:['USER']);
  }
}
class _Appeals extends AppealManagementControllerApi {
  @override Future<void> initializeWithJwt() async {}
  // This widget consumes the complete-list capability. Paging itself is
  // exercised against mock HTTP in appeal_management_controller_api_test.
  @override Future<List<AppealRecordModel>> listMyAppealsPaged({int pageSize=100,int maxPages=10}) async {
    return [for(var i=0;i<55;i++)
      AppealRecordModel(appealId:i+1,processStatus:i<53?'Unprocessed':'Rejected')];
  }
}
class _Fines extends FineInformationControllerApi {
  _Fines(this.status);
  final String status;
  @override Future<void> initializeWithJwt() async {}
  @override Future<List<FineInformation>> listFinesByDriver({required int driverId,int page=1,int size=20}) async =>
      page==1?[FineInformation(fineId:1,paymentStatus:status,unpaidAmount:40)]:[];
}
class _Progress extends ProgressControllerApi {
  @override Future<void> initializeWithJwt() async {}
  @override Future<List<ProgressItem>> listProgressItemsByUsername({required String username,Map<String,String>? headers}) async => [];
}
void main() {
  setUp(() {Get.testMode=true;SharedPreferences.setMockInitialValues({});Get.put<UserProfileService>(_ProfileService());});
  tearDown(() {Get.reset();});
  Future<void> mount(WidgetTester tester,String status) async {
    await tester.pumpWidget(MaterialApp(home:Scaffold(body:DriverHomeCounts(
      onOpen:(_){},fineApi:_Fines(status),appealApi:_Appeals(),progressApi:_Progress()))));
    await tester.pumpAndSettle();
  }
  testWidgets('首页按完整55条本人申诉统计53条未办结', (tester) async {
    await mount(tester,'Partial');
    expect(find.text('53'),findsOneWidget);
  });
  testWidgets('Unpaid罚款仍计入待缴费数量', (tester) async {
    await mount(tester,'Unpaid');
    expect(find.text('1'),findsOneWidget);
  });
  testWidgets('资料暂不可用时首页结束加载并允许重试', (tester) async {
    (Get.find<UserProfileService>() as _ProfileService).unavailable = true;
    await mount(tester,'Partial');
    expect(tester.takeException(),isNull);
    expect(find.text('重试'),findsOneWidget);
  });
}
