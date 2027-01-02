import 'dart:async';

import 'package:final_assignment_front/core/network/app_exception.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/features/dashboard/controllers/vehicle_controller.dart';
import 'package:final_assignment_front/features/model/vehicle_information.dart';
import 'package:final_assignment_front/features/vehicle/repositories/vehicle_repository.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:get/get.dart';

class _Repository implements VehicleRepository {
  List<VehicleInformation> rows = [
    VehicleInformation(
      vehicleId: 1,
      licensePlate: 'KEEP001',
      vehicleType: 'Car',
    ),
    VehicleInformation(
      vehicleId: 2,
      licensePlate: 'OTHER02',
      vehicleType: 'Car',
    ),
  ];
  Completer<List<VehicleInformation>>? pendingRead;
  Completer<VehicleInformation>? pendingWrite;
  Completer<void>? pendingDelete;
  final keys = <String>[];
  bool failExists = false;
  bool failWrite = false;
  bool failRead = false;

  @override
  Future<List<VehicleInformation>> getVehicles() async {
    if (failRead) {
      throw const AppException(type: AppErrorType.network, message: 'offline');
    }
    return pendingRead?.future ?? List.of(rows);
  }

  @override
  Future<VehicleInformation> createVehicle({
    required VehicleInformation vehicle,
    required String idempotencyKey,
  }) async {
    keys.add(idempotencyKey);
    if (failWrite) {
      throw const AppException(type: AppErrorType.network, message: 'offline');
    }
    if (pendingWrite != null) return pendingWrite!.future;
    rows.add(vehicle);
    return vehicle;
  }

  @override
  Future<VehicleInformation> updateVehicle({
    required int vehicleId,
    required VehicleInformation vehicle,
    required String idempotencyKey,
  }) async {
    keys.add(idempotencyKey);
    if (failWrite) {
      throw const AppException(type: AppErrorType.network, message: 'offline');
    }
    if (pendingWrite != null) return pendingWrite!.future;
    rows[rows.indexWhere((row) => row.vehicleId == vehicleId)] = vehicle;
    return vehicle;
  }

  @override
  Future<void> deleteVehicle({required int vehicleId}) async {
    if (pendingDelete != null) return pendingDelete!.future;
    rows.removeWhere((row) => row.vehicleId == vehicleId);
  }

  @override
  Future<bool> existsLicensePlate({required String licensePlate}) async {
    if (failExists) {
      throw const AppException(type: AppErrorType.network, message: 'offline');
    }
    return rows.any((row) => row.licensePlate == licensePlate);
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => super.noSuchMethod(invocation);
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUp(() => Get.testMode = true);
  tearDown(Get.reset);
  test(
    'vehicle mutations preserve the active filter and update one list',
    () async {
      final repository = _Repository();
      final controller = VehicleController(repository);
      await controller.loadVehicles(reset: true, query: 'KEEP');
      expect(controller.filteredVehicles, hasLength(1));
      expect(
        await controller.updateVehicle(
          vehicleId: 2,
          vehicle: VehicleInformation(vehicleId: 2, licensePlate: 'OTHER03'),
        ),
        isTrue,
      );
      expect(controller.filteredVehicles.map((row) => row.vehicleId), [1]);
      expect(
        await controller.createVehicle(
          VehicleInformation(vehicleId: 3, licensePlate: 'OTHER04'),
        ),
        isTrue,
      );
      expect(controller.filteredVehicles.map((row) => row.vehicleId), [1]);
      expect(await controller.deleteVehicle(1), isTrue);
      expect(controller.filteredVehicles, isEmpty);
      expect(controller.vehicles, hasLength(2));
      expect(repository.keys, everyElement(isNotEmpty));
      expect(repository.keys.toSet(), hasLength(2));
    },
  );

  test(
    'a failed vehicle existence check cannot mean the plate is available',
    () async {
      final controller = VehicleController(_Repository()..failExists = true);
      await expectLater(
        controller.existsLicensePlate('KEEP001'),
        throwsA(isA<AppException>()),
      );
    },
  );

  test(
    'failed writes preserve the displayed records and expose the error',
    () async {
      final repository = _Repository();
      final controller = VehicleController(repository);
      await controller.loadVehicles(reset: true, query: 'KEEP');
      repository.failWrite = true;
      expect(
        await controller.updateVehicle(
          vehicleId: 1,
          vehicle: VehicleInformation(vehicleId: 1, licensePlate: 'OTHER03'),
        ),
        isFalse,
      );
      expect(controller.filteredVehicles.single.licensePlate, 'KEEP001');
      expect(controller.errorMessage.value, contains('offline'));
      expect(controller.isLoading.value, isFalse);
    },
  );

  test('an older list read cannot undo a successful vehicle edit', () async {
    final repository = _Repository();
    final controller = VehicleController(repository);
    await controller.loadVehicles(reset: true);
    final oldRows = List<VehicleInformation>.of(repository.rows);
    repository.pendingRead = Completer<List<VehicleInformation>>();
    final read = controller.loadVehicles(reset: true);
    await Future<void>.delayed(Duration.zero);
    expect(
      await controller.updateVehicle(
        vehicleId: 1,
        vehicle: VehicleInformation(vehicleId: 1, licensePlate: 'NEW001'),
      ),
      isTrue,
    );
    repository.pendingRead!.complete(oldRows);
    await read;
    expect(controller.vehicles.first.licensePlate, 'NEW001');
  });

  for (final operation in ['create', 'update', 'delete']) {
    test('old account $operation cannot change the new account list', () async {
      final profiles = Get.put(UserProfileService());
      final repository = _Repository();
      final controller = Get.put(VehicleController(repository));
      await controller.loadVehicles(reset: true);
      repository.pendingWrite = Completer<VehicleInformation>();
      repository.pendingDelete = Completer<void>();
      final oldVehicle = VehicleInformation(
        vehicleId: 1,
        licensePlate: 'OLD001',
      );
      final write = operation == 'create'
          ? controller.createVehicle(oldVehicle)
          : operation == 'update'
          ? controller.updateVehicle(vehicleId: 1, vehicle: oldVehicle)
          : controller.deleteVehicle(1);
      await Future<void>.delayed(Duration.zero);
      profiles.clearSession();
      repository.rows = [
        VehicleInformation(vehicleId: 1, licensePlate: 'NEWSESSION'),
      ];
      await controller.loadVehicles(reset: true);
      repository.pendingWrite!.complete(oldVehicle);
      repository.pendingDelete!.complete();
      expect(await write, isFalse);
      expect(controller.vehicles.single.licensePlate, 'NEWSESSION');
      expect(controller.isLoading.value, isFalse);
    });
  }

  test('old read errors cannot replace the new account status', () async {
    final profiles = Get.put(UserProfileService());
    final repository = _Repository();
    final controller = Get.put(VehicleController(repository));
    await controller.loadVehicles(reset: true);
    final pending = Completer<List<VehicleInformation>>();
    repository.pendingRead = pending;
    final oldRead = controller.loadVehicles(reset: true);
    await Future<void>.delayed(Duration.zero);
    profiles.clearSession();
    repository.pendingRead = null;
    repository.rows = [
      VehicleInformation(vehicleId: 1, licensePlate: 'NEWSESSION'),
    ];
    await controller.loadVehicles(reset: true);
    pending.completeError(
      const AppException(type: AppErrorType.network, message: 'old failure'),
    );
    await oldRead;
    expect(controller.errorMessage.value, isEmpty);
    expect(controller.vehicles.single.licensePlate, 'NEWSESSION');
    expect(controller.isLoading.value, isFalse);
  });

  test('create during the initial read restores a complete snapshot', () async {
    final repository = _Repository();
    final pending = Completer<List<VehicleInformation>>();
    repository.pendingRead = pending;
    final controller = VehicleController(repository);
    final initial = controller.loadVehicles(reset: true);
    await Future<void>.delayed(Duration.zero);
    repository.pendingRead = null;
    final write = controller.createVehicle(
      VehicleInformation(vehicleId: 3, licensePlate: 'NEW003'),
    );
    pending.complete(List.of(repository.rows.take(2)));
    await initial;
    expect(await write, isTrue);
    expect(controller.vehicles, hasLength(3));
    expect(controller.hasCompleteSnapshot, isTrue);
  });

  test(
    'a committed create stays successful when its snapshot refresh fails',
    () async {
      final repository = _Repository()..failRead = true;
      final controller = VehicleController(repository);
      await controller.loadVehicles(reset: true);
      expect(
        await controller.createVehicle(
          VehicleInformation(vehicleId: 3, licensePlate: 'NEW003'),
        ),
        isTrue,
      );
      expect(controller.hasCompleteSnapshot, isFalse);
      expect(controller.errorMessage.value, contains('未完整加载'));
      expect(
        repository.keys,
        hasLength(1),
        reason: 'The successful command must never be retried by projection recovery.',
      );
      expect(controller.isLoading.value, isFalse);
    },
  );
}
