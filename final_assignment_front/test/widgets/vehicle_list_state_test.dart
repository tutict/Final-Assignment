import 'dart:convert';

import 'package:final_assignment_front/core/auth/auth_service.dart';
import 'package:final_assignment_front/core/auth/user_profile.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/core/network/app_exception.dart';
import 'package:final_assignment_front/core/theme/theme_controller.dart';
import 'package:final_assignment_front/features/dashboard/controllers/manager_dashboard_controller.dart';
import 'package:final_assignment_front/features/dashboard/views/manager/pages/main_process/vehicle_list.dart';
import 'package:final_assignment_front/features/model/vehicle_information.dart';
import 'package:final_assignment_front/features/vehicle/controllers/vehicle_controller.dart';
import 'package:final_assignment_front/features/vehicle/repositories/vehicle_repository.dart';
import 'package:final_assignment_front/utils/services/auth_token_store.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:get/get.dart';
import 'package:material_ui/material_ui.dart';
import 'package:shared_preferences/shared_preferences.dart';

class _Profiles extends UserProfileService {
  bool available = true;
  @override
  Future<UserProfile> getProfile() async {
    if (!available) {
      throw const AppException(
        type: AppErrorType.network,
        message: 'profile offline',
      );
    }
    return const UserProfile(
      authUserId: 1,
      username: 'manager',
      roles: ['ADMIN'],
    );
  }
}

class _Repository implements VehicleRepository {
  final rows = [
    VehicleInformation(
      vehicleId: 1,
      licensePlate: '黑A11111',
      vehicleType: 'Car',
      ownerName: 'Synthetic owner',
    ),
  ];
  @override
  Future<List<VehicleInformation>> getVehicles() async => List.of(rows);
  @override
  Future<List<String>> autocompleteLicensePlatesGlobal({
    required String prefix,
    int size = 10,
  }) async => [];
  @override
  Future<VehicleInformation> updateVehicle({
    required int vehicleId,
    required VehicleInformation vehicle,
    required String idempotencyKey,
  }) async {
    rows[0] = vehicle;
    return vehicle;
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const storage = MethodChannel('plugins.it_nomads.com/flutter_secure_storage');
  setUp(() async {
    Get.testMode = true;
    SharedPreferences.setMockInitialValues({});
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(storage, (_) async => null);
    String encode(Object value) =>
        base64Url.encode(utf8.encode(jsonEncode(value))).replaceAll('=', '');
    await AuthTokenStore.instance.setJwtToken(
      '${encode({'alg': 'HS256'})}.'
      '${encode({
        'sub': 'manager',
        'roles': ['ADMIN'],
        'exp': DateTime.now().millisecondsSinceEpoch ~/ 1000 + 7200,
      })}.signature',
    );
    Get.put(ThemeController());
    Get.put(AuthService());
  });
  tearDown(() {
    Get.reset();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(storage, null);
  });

  testWidgets('vehicle page recovers through retry after a profile failure', (
    tester,
  ) async {
    final profiles = Get.put<UserProfileService>(
      _Profiles()..available = false,
    ) as _Profiles;
    Get.put(ManagerDashboardController());
    Get.put(VehicleController(_Repository()));
    await tester.pumpWidget(const MaterialApp(home: VehicleList()));
    await tester.pumpAndSettle();
    expect(find.textContaining('profile offline'), findsOneWidget);
    profiles.available = true;
    await tester.tap(find.text('重试'));
    await tester.pumpAndSettle();
    expect(find.text('黑A11111'), findsOneWidget);
    expect(find.textContaining('profile offline'), findsNothing);
  });

  testWidgets('vehicle page renders edits from its controller immediately', (
    tester,
  ) async {
    Get.put<UserProfileService>(_Profiles());
    Get.put(ManagerDashboardController());
    final controller = Get.put(VehicleController(_Repository()));
    await tester.pumpWidget(const MaterialApp(home: VehicleList()));
    await tester.pumpAndSettle();
    expect(find.text('黑A11111'), findsOneWidget);
    expect(
      await controller.updateVehicle(
        vehicleId: 1,
        vehicle: VehicleInformation(vehicleId: 1, licensePlate: '黑A22222'),
      ),
      isTrue,
    );
    await tester.pumpAndSettle();
    expect(find.text('黑A22222'), findsOneWidget);
    expect(find.text('黑A11111'), findsNothing);
  });

  testWidgets('vehicle search keeps focus when its results become empty', (
    tester,
  ) async {
    await tester.binding.setSurfaceSize(const Size(1200, 900));
    addTearDown(() => tester.binding.setSurfaceSize(null));
    Get.put<UserProfileService>(_Profiles());
    Get.put(ManagerDashboardController());
    Get.put(VehicleController(_Repository()));
    await tester.pumpWidget(const MaterialApp(home: VehicleList()));
    await tester.pumpAndSettle();
    final search = find.byWidgetPredicate(
      (widget) => widget is TextField &&
          widget.decoration?.hintText == '搜索车牌号',
    );
    await tester.tap(search);
    await tester.enterText(search, 'NO-MATCH');
    await tester.pumpAndSettle();
    expect(find.text('未找到符合条件的车辆'), findsOneWidget);
    expect(tester.widget<TextField>(search).controller!.text, 'NO-MATCH');
    expect(tester.widget<TextField>(search).focusNode!.hasFocus, isTrue);
  });
}
