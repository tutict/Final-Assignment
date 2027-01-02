import 'dart:async';

import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/core/errors/app_exception.dart';
import 'package:final_assignment_front/core/errors/exception_mapper.dart';
import 'package:final_assignment_front/core/utils/app_logger.dart';
import 'package:final_assignment_front/features/model/vehicle_information.dart';
import 'package:final_assignment_front/features/vehicle/repositories/vehicle_repository.dart';
import 'package:final_assignment_front/shared/controllers/base_list_controller.dart';
import 'package:get/get.dart';
import 'package:uuid/uuid.dart';

class VehicleController extends BaseListController<VehicleInformation> {
  VehicleController(this._repository);

  final VehicleRepository _repository;
  final Uuid _uuid = const Uuid();
  RxList<VehicleInformation> get vehicles => items;
  final filteredVehicles = <VehicleInformation>[].obs;
  final hasMore = true.obs;
  final searchType = 'licensePlate'.obs;
  final query = ''.obs;
  final startDate = Rxn<DateTime>();
  final endDate = Rxn<DateTime>();
  Future<void>? _loading;
  int _dataRevision = 0;
  int _profileRevision = 0;
  int _writes = 0;
  bool _hasSnapshot = false;
  bool get hasCompleteSnapshot => _hasSnapshot;
  Worker? _sessionWorker;

  @override
  void onInit() {
    if (Get.isRegistered<UserProfileService>()) {
      _sessionWorker = ever(Get.find<UserProfileService>().sessionRevision, (
        _,
      ) {
        _dataRevision++;
        _profileRevision++;
        _writes = 0;
        _hasSnapshot = false;
        _loading = null;
        vehicles.clear();
        filteredVehicles.clear();
        hasMore.value = true;
        query.value = '';
        searchType.value = 'licensePlate';
        startDate.value = null;
        endDate.value = null;
        errorMessage.value = '';
        isLoading.value = false;
      });
    }
    super.onInit();
  }

  @override
  Future<void> fetchData() => loadVehicles(reset: true);

  Future<void> loadVehicles({bool reset = false, String? query}) {
    if (query != null) applyFilters(query);
    if (_loading != null) return _loading!;
    if (!reset && !hasMore.value) return Future<void>.value();
    final revision = _dataRevision;
    final profileRevision = _profileRevision;
    late final Future<void> loading;
    loading = _loadSnapshot(profileRevision, revision).whenComplete(() {
      if (identical(_loading, loading)) _loading = null;
      if (_isCurrent(profileRevision)) _updateLoading();
    });
    _loading = loading;
    errorMessage.value = '';
    _updateLoading();
    return loading;
  }

  bool _isCurrent(int revision) => revision == _profileRevision && !isClosed;

  void _updateLoading() => isLoading.value = _loading != null || _writes > 0;

  Future<void> _loadSnapshot(int profileRevision, int revision) async {
    try {
      final loaded = await _repository.getVehicles();
      if (!_isCurrent(profileRevision) || revision != _dataRevision) return;
      vehicles.assignAll(loaded);
      _hasSnapshot = true;
      hasMore.value = false;
      applyFilters();
    } catch (error, trace) {
      if (!_isCurrent(profileRevision) || revision != _dataRevision) return;
      errorMessage.value = _hasSnapshot
          ? getErrorMessage(error)
          : '数据未完整加载: ${getErrorMessage(error)}';
      onAsyncError(error, trace);
    }
  }

  void applyFilters([String? value]) {
    if (value != null) query.value = value;
    final normalized = query.value.trim().toLowerCase();
    final start = startDate.value;
    final end = endDate.value;
    filteredVehicles.assignAll(
      vehicles.where((vehicle) {
        final text = searchType.value == 'vehicleType'
            ? vehicle.vehicleType
            : vehicle.licensePlate;
        final matchesQuery =
            normalized.isEmpty ||
            (text ?? '').toLowerCase().contains(normalized);
        final date = vehicle.firstRegistrationDate;
        final matchesDates =
            start == null ||
            end == null ||
            (date != null &&
                !date.isBefore(start) &&
                date.isBefore(end.add(const Duration(days: 1))));
        return matchesQuery && matchesDates;
      }),
    );
    errorMessage.value = !_hasSnapshot
        ? '车辆列表尚未完整加载，请刷新列表'
        : filteredVehicles.isNotEmpty
        ? ''
        : vehicles.isEmpty
        ? '当前没有车辆记录'
        : '未找到符合条件的车辆';
  }

  void setSearchType(String value) {
    searchType.value = value;
    startDate.value = null;
    endDate.value = null;
    applyFilters('');
  }

  void setDateRange(DateTime? start, DateTime? end) {
    startDate.value = start;
    endDate.value = end;
    applyFilters();
  }

  void clearFilters() {
    searchType.value = 'licensePlate';
    startDate.value = null;
    endDate.value = null;
    applyFilters('');
  }

  Future<List<String>> autocompleteSuggestions(String prefix) async {
    final revision = _profileRevision;
    final normalized = prefix.trim();
    if (normalized.isEmpty) return [];
    try {
      final suggestions = searchType.value == 'vehicleType'
          ? await _repository.autocompleteTypesGlobal(prefix: normalized)
          : await _repository.autocompleteLicensePlatesGlobal(
              prefix: normalized,
            );
      if (!_isCurrent(revision)) return [];
      return suggestions
          .where(
            (item) => item.toLowerCase().contains(normalized.toLowerCase()),
          )
          .toList();
    } catch (error) {
      if (_isCurrent(revision)) errorMessage.value = getErrorMessage(error);
      return [];
    }
  }

  Future<bool> createVehicle(VehicleInformation vehicle) =>
      _runBool((isCurrent) async {
        final created = await _repository.createVehicle(
          vehicle: vehicle,
          idempotencyKey: _uuid.v4(),
        );
        if (!isCurrent()) return;
        _dataRevision++;
        vehicles.add(created);
        applyFilters();
      });

  Future<bool> updateVehicle({
    required int vehicleId,
    required VehicleInformation vehicle,
  }) => _runBool((isCurrent) async {
    final updated = await _repository.updateVehicle(
      vehicleId: vehicleId,
      vehicle: vehicle,
      idempotencyKey: _uuid.v4(),
    );
    if (!isCurrent()) return;
    _dataRevision++;
    final index = vehicles.indexWhere((item) => item.vehicleId == vehicleId);
    if (index >= 0) {
      vehicles[index] = updated;
    } else {
      vehicles.add(updated);
    }
    applyFilters();
  });

  Future<bool> deleteVehicle(int vehicleId) => _runBool((isCurrent) async {
    await _repository.deleteVehicle(vehicleId: vehicleId);
    if (!isCurrent()) return;
    _dataRevision++;
    vehicles.removeWhere((item) => item.vehicleId == vehicleId);
    applyFilters();
  });

  Future<bool> existsLicensePlate(String licensePlate) async {
    final revision = _profileRevision;
    try {
      final exists = await _repository.existsLicensePlate(
        licensePlate: licensePlate,
      );
      if (!_isCurrent(revision)) {
        throw AppException.http(409, '账号已切换，请重新操作');
      }
      return exists;
    } catch (error) {
      if (_isCurrent(revision)) errorMessage.value = getErrorMessage(error);
      rethrow;
    }
  }

  Future<bool> _runBool(Future<void> Function(bool Function()) action) async {
    final revision = _profileRevision;
    bool isCurrent() => _isCurrent(revision);
    _writes++;
    errorMessage.value = '';
    _updateLoading();
    try {
      await action(isCurrent);
      if (!isCurrent()) return false;
      if (!_hasSnapshot) {
        // The write succeeded. Refresh its incomplete projection once without
        // retrying the command or treating a read failure as a failed write.
        _loading = null;
        await loadVehicles(reset: true);
      }
      return isCurrent();
    } catch (error, trace) {
      if (isCurrent()) {
        errorMessage.value = getErrorMessage(error);
        onAsyncError(error, trace);
      }
      return false;
    } finally {
      if (isCurrent()) {
        _writes--;
        _updateLoading();
      }
    }
  }

  @override
  String getErrorMessage(Object error) =>
      (error is AppException ? error : ExceptionMapper.map(error)).message;

  @override
  void onAsyncError(Object error, StackTrace stackTrace) {
    AppLogger.error(
      'Vehicle operation failed: ${getErrorMessage(error)}',
      stackTrace: stackTrace,
    );
  }

  @override
  void onClose() {
    _dataRevision++;
    _profileRevision++;
    _sessionWorker?.dispose();
    super.onClose();
  }
}
