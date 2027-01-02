// ignore_for_file: use_build_context_synchronously
import 'package:final_assignment_front/features/dashboard/views/manager/pages/main_process/manager_record_table.dart';
import 'package:final_assignment_front/core/auth/role_utils.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';

import 'package:final_assignment_front/features/dashboard/controllers/manager_dashboard_controller.dart';
import 'package:final_assignment_front/features/vehicle/controllers/vehicle_controller.dart';
import 'package:final_assignment_front/features/dashboard/views/manager/pages/main_process/manager_business_page_chrome.dart';
import 'package:final_assignment_front/features/dashboard/views/shared/widgets/dashboard_chrome.dart';
import 'package:final_assignment_front/features/dashboard/views/shared/widgets/dashboard_page_template.dart';
import 'package:final_assignment_front/features/dashboard/views/shared/widgets/page_auth_mixin.dart';
import 'package:final_assignment_front/core/network/app_exception.dart';
import 'package:final_assignment_front/features/model/vehicle_information.dart';
import 'package:final_assignment_front/shared/dialogs/app_dialog.dart';
import 'package:final_assignment_front/utils/widgets/index.dart';
import 'package:material_ui/material_ui.dart';
import 'package:get/get.dart';

// Utility methods for validation
bool isValidLicensePlate(String value) {
  final regex = RegExp(r'^[\u4e00-\u9fa5][A-Za-z][A-Za-z0-9]{5,6}$');
  return regex.hasMatch(value);
}

bool isValidIdCardNumber(String value) {
  final regex = RegExp(r'^\d{15}$|^\d{17}[\dX]$');
  return regex.hasMatch(value);
}

bool isValidPhoneNumber(String value) {
  final regex = RegExp(r'^1[3-9]\d{9}$');
  return regex.hasMatch(value);
}

String generateIdempotencyKey() {
  return DateTime.now().millisecondsSinceEpoch.toString();
}

String formatDate(DateTime? date) {
  if (date == null) return '未设置';
  return "${date.year}-${date.month.toString().padLeft(2, '0')}-${date.day.toString().padLeft(2, '0')}";
}

class VehicleList extends StatefulWidget {
  const VehicleList({super.key});

  @override
  State<VehicleList> createState() => _VehicleListState();
}

class _VehicleListState extends State<VehicleList> with PageAuthMixin {
  final ManagerDashboardController controller = Get.find<ManagerDashboardController>();
  final VehicleController vehicleController = Get.find<VehicleController>();
  late final TextEditingController _searchController;
  bool _isAdmin = false;
  bool _initializing = true;
  String? _authError;

  @override
  void initState() {
    super.initState();
    _searchController = TextEditingController(text: vehicleController.query.value);
    _initialize();
  }

  @override
  void dispose() {
    _searchController.dispose();
    super.dispose();
  }

  Future<void> _initialize() async {
    if (!mounted) return;
    setState(() {
      _initializing = true;
      _authError = null;
    });
    try {
      final roles = await requireManagerRoles();
      if (!mounted || roles == null) return;
      _isAdmin = roles.isNotEmpty;
      if (!_isAdmin) {
        _authError = '权限不足：仅管理员可访问此页面';
        return;
      }
      await vehicleController.loadVehicles(reset: true);
    } catch (error) {
      _authError = authErrorMessage(error);
    } finally {
      if (mounted) setState(() => _initializing = false);
    }
  }

  Future<List<String>> _fetchAutocompleteSuggestions(String prefix) async {
    try {
      if (await ensureFreshJwt() == null) return [];
      return await vehicleController.autocompleteSuggestions(prefix);
    } catch (error) {
      vehicleController.errorMessage.value = authErrorMessage(error);
      return [];
    }
  }

  Future<void> _refreshVehicleList({String? query}) async {
    if (!_isAdmin) return;
    if (query == null) {
      vehicleController.clearFilters();
      _searchController.clear();
    } else {
      vehicleController.applyFilters(query);
    }
    await vehicleController.loadVehicles(reset: true);
  }

  void _goToDetailPage(VehicleInformation vehicle) {
    Navigator.push(context, MaterialPageRoute(
        builder: (context) => VehicleDetailPage(vehicle: vehicle)));
  }

  void _createVehicle() {
    Navigator.push(context, MaterialPageRoute(builder: (context) => const AddVehiclePage()));
  }

  void _editVehicle(VehicleInformation vehicle) {
    Navigator.push(context, MaterialPageRoute(
        builder: (context) => EditVehiclePage(vehicle: vehicle)));
  }

  Future<void> _deleteVehicle(int vehicleId) async {
    final confirm = await AppDialog.showConfirmDelete(context,
        itemName: '该车辆信息', extraWarning: '此操作不可撤销。');
    if (confirm != true || !mounted) return;
    try {
      if (await ensureFreshJwt() == null) return;
      if (!await vehicleController.deleteVehicle(vehicleId)) {
        _showSnackBar(vehicleController.errorMessage.value, isError: true);
      }
    } catch (error) {
      _showSnackBar(authErrorMessage(error), isError: true);
    }
  }

  Widget _buildSearchField(ThemeData themeData) {
    return SearchFilterBar(
      controller: _searchController,
      fillColor: themeData.colorScheme.surfaceContainerLowest,
      searchTypes: const [
        SearchFilterOption(value: 'licensePlate', label: '按车牌号', hintText: '搜索车牌号'),
        SearchFilterOption(value: 'vehicleType', label: '按车辆类型', hintText: '搜索车辆类型'),
      ],
      selectedSearchType: vehicleController.searchType.value,
      onTypeChanged: (value) {
        vehicleController.setSearchType(value);
        _searchController.clear();
      },
      suggestions: _fetchAutocompleteSuggestions,
      showDateRange: true,
      startDate: vehicleController.startDate.value,
      endDate: vehicleController.endDate.value,
      firstDate: DateTime(1900),
      dateRangeTextBuilder: (start, end) => '首次注册日期: ${formatDate(start)} 至 ${formatDate(end)}',
      dateRangePlaceholder: '选择首次注册日期范围',
      dateRangeTooltip: '按首次注册日期范围搜索',
      dateRangeHelpText: '选择首次注册日期范围',
      onDateRangeChanged: (range) => vehicleController.setDateRange(range?.start, range?.end),
      onSearch: vehicleController.applyFilters,
      onClear: () {
        _searchController.clear();
        vehicleController.applyFilters('');
      },
    );
  }

  @override
  Widget build(BuildContext context) => Obx(() {
    final themeData = controller.currentBodyTheme.value;
    return DashboardPageTemplate(
      theme: themeData, title: '车辆管理', pageType: DashboardPageType.manager,
      bodyIsScrollable: true, padding: EdgeInsets.zero,
      actions: [
        if (_isAdmin) ...[
          DashboardPageBarAction(icon: Icons.add, onPressed: _createVehicle, tooltip: '添加车辆'),
          DashboardPageBarAction(icon: Icons.refresh, onPressed: () => _refreshVehicleList(), tooltip: '刷新列表'),
        ],
      ],
      body: ManagerBusinessPageChrome(
        icon: Icons.directions_car_filled_outlined, title: '车辆管理',
        subtitle: '查询车辆档案，维护车牌、类型和登记信息。',
        totalCount: vehicleController.vehicles.length,
        totalKnown: vehicleController.hasCompleteSnapshot,
        visibleCount: vehicleController.filteredVehicles.length,
        searchBar: _buildSearchField(themeData),
        onRefresh: () => _refreshVehicleList(),
        isLoading: _initializing || vehicleController.isLoading.value,
        errorMessage: _authError ?? vehicleController.errorMessage.value,
        emptyMessage: vehicleController.filteredVehicles.isEmpty && vehicleController.errorMessage.value.isEmpty
            ? '当前没有车辆记录' : '',
        onRetry: () => _authError != null ? _initialize() : _refreshVehicleList(),
        child: ManagerRecordTable(
          rows: [
            for (final vehicle in vehicleController.filteredVehicles)
              ManagerTableRow(
                cells: [
                  ManagerTableCell(label: '车牌', value: vehicle.licensePlate ?? '未知车牌'),
                  ManagerTableCell(label: '类型', value: vehicle.vehicleType ?? '未知类型'),
                  ManagerTableCell(label: '车主', value: vehicle.ownerName ?? '未知车主'),
                  ManagerTableCell(label: '状态', value: vehicle.currentStatus ?? '无'),
                ],
                actions: [
                  ManagerRecordAction(label: '详情', onPressed: () => _goToDetailPage(vehicle)),
                  if (_isAdmin) ManagerRecordAction(label: '编辑', onPressed: () => _editVehicle(vehicle)),
                  if (_isAdmin) ManagerRecordAction(label: '删除', danger: true, onPressed: () {
                    final vehicleId = vehicle.vehicleId;
                    if (vehicleId == null) {
                      _showSnackBar('无法删除：缺少车辆编号', isError: true);
                      return;
                    }
                    _deleteVehicle(vehicleId);
                  }),
                ],
              ),
          ],
        ),
      ),
    );
  });

  void _showSnackBar(String message, {bool isError = false}) {
    if (!mounted) return;
    showManagerBusinessToast(context, message: message, isError: isError);
  }
}

class AddVehiclePage extends StatefulWidget {
  final VoidCallback? onVehicleAdded;

  const AddVehiclePage({super.key, this.onVehicleAdded});

  @override
  State<AddVehiclePage> createState() => _AddVehiclePageState();
}

class _AddVehiclePageState extends State<AddVehiclePage> with PageAuthMixin {
  final VehicleController vehicleController = Get.find<VehicleController>();
  final _formKey = GlobalKey<FormState>();
  final _licensePlateController = TextEditingController();
  final _vehicleTypeController = TextEditingController();
  final _ownerNameController = TextEditingController();
  final _idCardNumberController = TextEditingController();
  final _contactNumberController = TextEditingController();
  final _engineNumberController = TextEditingController();
  final _frameNumberController = TextEditingController();
  final _vehicleColorController = TextEditingController();
  final _firstRegistrationDateController = TextEditingController();
  final _currentStatusController = TextEditingController();
  bool _isLoading = false;
  final ManagerDashboardController controller =
      Get.find<ManagerDashboardController>();

  @override
  void initState() {
    super.initState();
    _initialize();
  }

  Future<void> _initialize() async {
    setState(() => _isLoading = true);
    try {
      final claims = await ensureFreshJwt();
      if (claims == null) return;
      final username = claims['sub']?.toString() ?? '';
      if (username.isEmpty) throw Exception('JWT 中未找到用户名');
      setState(() {
        _contactNumberController.text = '';
      });
    } catch (e) {
      _showSnackBar('页面没有准备好，请稍后重试。', isError: true);
    } finally {
      setState(() => _isLoading = false);
    }
  }

  @override
  void dispose() {
    _licensePlateController.dispose();
    _vehicleTypeController.dispose();
    _ownerNameController.dispose();
    _idCardNumberController.dispose();
    _contactNumberController.dispose();
    _engineNumberController.dispose();
    _frameNumberController.dispose();
    _vehicleColorController.dispose();
    _firstRegistrationDateController.dispose();
    _currentStatusController.dispose();
    super.dispose();
  }

  Future<void> _submitVehicle() async {
    if (!_formKey.currentState!.validate()) return;
    final licensePlate = '黑A${_licensePlateController.text.trim()}';
    if (!isValidLicensePlate(licensePlate)) {
      _showSnackBar('车牌号格式无效，请输入有效车牌号（例如：黑A12345）', isError: true);
      return;
    }
    setState(() => _isLoading = true);
    try {
      if (await ensureFreshJwt() == null) return;
      if (await vehicleController.existsLicensePlate(licensePlate)) {
        _showSnackBar('车牌号已存在，请使用其他车牌号', isError: true);
        return;
      }
      final idCardNumber = _idCardNumberController.text.trim();
      if (!isValidIdCardNumber(idCardNumber)) {
        _showSnackBar('身份证号码格式无效，请输入有效的15或18位身份证号码', isError: true);
        return;
      }
      final vehiclePayload = {
        'vehicleId': null,
        'licensePlate': licensePlate,
        'vehicleType': _vehicleTypeController.text.trim(),
        'ownerName': _ownerNameController.text.trim(),
        'idCardNumber': idCardNumber,
        'contactNumber': _contactNumberController.text.trim().isEmpty
            ? null
            : _contactNumberController.text.trim(),
        'engineNumber': _engineNumberController.text.trim().isEmpty
            ? null
            : _engineNumberController.text.trim(),
        'frameNumber': _frameNumberController.text.trim().isEmpty
            ? null
            : _frameNumberController.text.trim(),
        'vehicleColor': _vehicleColorController.text.trim().isEmpty
            ? null
            : _vehicleColorController.text.trim(),
        'firstRegistrationDate': _firstRegistrationDateController.text.isEmpty
            ? null
            : '${_firstRegistrationDateController.text.trim()}T00:00:00.000',
        'currentStatus': _currentStatusController.text.trim().isEmpty
            ? 'Active'
            : _currentStatusController.text.trim(),
      };
      final created = await vehicleController.createVehicle(
        VehicleInformation.fromJson(vehiclePayload),
      );
      if (!created) {
        throw Exception(vehicleController.errorMessage.value);
      }
      _showSnackBar('创建车辆成功！');
      if (mounted) {
        Navigator.pop(context, true);
        widget.onVehicleAdded?.call();
      }
    } on AppException catch (e) {
      _showSnackBar(authErrorMessage(e), isError: true);
    } catch (e) {
      _showSnackBar('没有创建成功，请重试。', isError: true);
    } finally {
      if (mounted) setState(() => _isLoading = false);
    }
  }

  void _showSnackBar(String message, {bool isError = false}) {
    if (!mounted) return;
    showManagerBusinessToast(context, message: message, isError: isError);
  }

  Future<void> _pickDate() async {
    final pickedDate = await showDatePicker(
      context: context,
      initialDate: DateTime.now(),
      firstDate: DateTime(1900),
      lastDate: DateTime.now(),
      builder: (context, child) => Theme(
        data: controller.currentBodyTheme.value.copyWith(
          colorScheme: controller.currentBodyTheme.value.colorScheme.copyWith(
            primary: controller.currentBodyTheme.value.colorScheme.primary,
            onPrimary: controller.currentBodyTheme.value.colorScheme.onPrimary,
          ),
        ),
        child: child!,
      ),
    );
    if (pickedDate != null && mounted) {
      setState(
          () => _firstRegistrationDateController.text = formatDate(pickedDate));
    }
  }

  Widget _buildTextField(
      String label, TextEditingController controller, ThemeData themeData,
      {TextInputType? keyboardType,
      bool readOnly = false,
      VoidCallback? onTap,
      bool required = false,
      String? prefix,
      int? maxLength,
      String? Function(String?)? validator}) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6.0),
      child: AppTextFormField(
        label: label,
        controller: controller,
        helperText: label == '车牌号'
            ? '请输入车牌号后缀，例如：12345'
            : label == '身份证号码'
                ? '请输入15或18位身份证号码'
                : label == '联系电话'
                    ? '请输入11位手机号码'
                    : null,
        prefixText: prefix,
        suffix: readOnly && label == '首次录入车牌号的日期'
            ? Icon(Icons.calendar_today,
                size: 18, color: themeData.colorScheme.primary)
            : null,
        keyboardType: keyboardType,
        readOnly: readOnly,
        onTap: onTap,
        maxLength: maxLength,
        validator: validator ??
            (value) {
              final trimmedValue = value?.trim() ?? '';
              if (required && trimmedValue.isEmpty) return '$label不能为空';
              if (label == '车牌号' && trimmedValue.isNotEmpty) {
                final fullPlate = '黑A$trimmedValue';
                if (fullPlate.length > 20) return '车牌号不能超过20个字符';
                if (!isValidLicensePlate(fullPlate)) {
                  return '车牌号格式无效（例如：黑A12345）';
                }
              }
              if (label == '车辆类型' && trimmedValue.length > 50) {
                return '车辆类型不能超过50个字符';
              }
              if (label == '车主姓名' && trimmedValue.length > 100) {
                return '车主姓名不能超过100个字符';
              }
              if (label == '身份证号码') {
                if (trimmedValue.isEmpty) return '身份证号码不能为空';
                if (trimmedValue.length > 18) {
                  return '身份证号码不能超过18个字符';
                }
                if (!isValidIdCardNumber(trimmedValue)) {
                  return '身份证号码格式无效';
                }
              }
              if (label == '联系电话' && trimmedValue.isNotEmpty) {
                if (trimmedValue.length > 20) return '联系电话不能超过20个字符';
                if (!isValidPhoneNumber(trimmedValue)) {
                  return '请输入有效的11位手机号码';
                }
              }
              if (label == '发动机号' && trimmedValue.length > 50) {
                return '发动机号不能超过50个字符';
              }
              if (label == '车架号' && trimmedValue.length > 50) {
                return '车架号不能超过50个字符';
              }
              if (label == '车身颜色' && trimmedValue.length > 50) {
                return '车身颜色不能超过50个字符';
              }
              if (label == '首次录入车牌号的日期' && trimmedValue.isNotEmpty) {
                final date = DateTime.tryParse('$trimmedValue 00:00:00.000');
                if (date == null) return '无效的日期格式';
                if (date.isAfter(DateTime.now())) {
                  return '首次录入日期不能晚于当前日期';
                }
              }
              if (label == '当前状态' && trimmedValue.length > 50) {
                return '当前状态不能超过50个字符';
              }
              return null;
            },
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Obx(() {
      final themeData = controller.currentBodyTheme.value;
      return DashboardPageTemplate(
        theme: themeData,
        title: '添加新车辆',
        reading: true,
        pageType: widget.onVehicleAdded != null
            ? DashboardPageType.custom
            : DashboardPageType.manager,
        bodyIsScrollable: true,
        padding: EdgeInsets.zero,
        body: Padding(
          padding: const EdgeInsets.all(16.0),
          child: _isLoading
              ? const LoadingView()
              : Form(
                  key: _formKey,
                  child: Column(
                    children: [
                      Expanded(
                        child: SingleChildScrollView(
                    child: Column(
                      children: [
                        DashboardPanel(
                          padding: const EdgeInsets.all(16.0),
                          child: Column(
                              children: [
                                if (widget.onVehicleAdded != null)
                                  Text(
                                    '您当前没有车辆记录，请添加新车辆',
                                    style: themeData.textTheme.titleMedium
                                        ?.copyWith(
                                            color:
                                                themeData.colorScheme.onSurface,
                                            fontWeight: FontWeight.w800),
                                  ),
                                if (widget.onVehicleAdded != null)
                                  const SizedBox(height: 16),
                                _buildTextField(
                                    '车牌号', _licensePlateController, themeData,
                                    required: true,
                                    prefix: '黑A',
                                    maxLength: 17),
                                _buildTextField(
                                    '车辆类型', _vehicleTypeController, themeData,
                                    required: true, maxLength: 50),
                                _buildTextField(
                                    '车主姓名', _ownerNameController, themeData,
                                    required: true, maxLength: 100),
                                _buildTextField(
                                    '身份证号码', _idCardNumberController, themeData,
                                    required: true,
                                    keyboardType: TextInputType.number,
                                    maxLength: 18),
                                _buildTextField(
                                    '联系电话', _contactNumberController, themeData,
                                    keyboardType: TextInputType.phone,
                                    maxLength: 20),
                                _buildTextField(
                                    '发动机号', _engineNumberController, themeData,
                                    maxLength: 50),
                                _buildTextField(
                                    '车架号', _frameNumberController, themeData,
                                    maxLength: 50),
                                _buildTextField(
                                    '车身颜色', _vehicleColorController, themeData,
                                    maxLength: 50),
                                _buildTextField('首次录入车牌号的日期',
                                    _firstRegistrationDateController, themeData,
                                    readOnly: true, onTap: _pickDate),
                                _buildTextField(
                                    '当前状态', _currentStatusController, themeData,
                                    maxLength: 50),
                              ],
                            ),
                        ),
                        
                      ],
                    ),
                  ),
                      ),
                      Align(
                        alignment: Alignment.centerRight,
                        child: ElevatedButton(
                          onPressed: _submitVehicle,
                          style: ElevatedButton.styleFrom(
                            backgroundColor: themeData.colorScheme.primary,
                            foregroundColor: themeData.colorScheme.onPrimary,
                            shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(8)),
                            padding: const EdgeInsets.symmetric(
                                vertical: 14.0, horizontal: 20.0),
                            textStyle: themeData.textTheme.labelLarge
                                ?.copyWith(fontWeight: FontWeight.w800),
                          ),
                          child: const Text('提交'),
                        ),
                      ),
                    ],
                  ),
                ),
        ),
      );
    });
  }
}

class EditVehiclePage extends StatefulWidget {
  final VehicleInformation vehicle;

  const EditVehiclePage({super.key, required this.vehicle});

  @override
  State<EditVehiclePage> createState() => _EditVehiclePageState();
}

class _EditVehiclePageState extends State<EditVehiclePage> with PageAuthMixin {
  final VehicleController vehicleController = Get.find<VehicleController>();
  final _formKey = GlobalKey<FormState>();
  final _licensePlateController = TextEditingController();
  final _vehicleTypeController = TextEditingController();
  final _ownerNameController = TextEditingController();
  final _idCardNumberController = TextEditingController();
  final _contactNumberController = TextEditingController();
  final _engineNumberController = TextEditingController();
  final _frameNumberController = TextEditingController();
  final _vehicleColorController = TextEditingController();
  final _firstRegistrationDateController = TextEditingController();
  final _currentStatusController = TextEditingController();
  bool _isLoading = false;
  final ManagerDashboardController controller =
      Get.find<ManagerDashboardController>();

  @override
  void initState() {
    super.initState();
    _initialize();
  }

  Future<void> _initialize() async {
    setState(() => _isLoading = true);
    try {
      if (await ensureFreshJwt() == null) return;
      _initializeFields();
    } catch (e) {
      _showSnackBar('页面没有准备好，请稍后重试。', isError: true);
    } finally {
      setState(() => _isLoading = false);
    }
  }

  void _initializeFields() {
    setState(() {
      _licensePlateController.text =
          widget.vehicle.licensePlate?.replaceFirst('黑A', '') ?? '';
      _vehicleTypeController.text = widget.vehicle.vehicleType ?? '';
      _ownerNameController.text = widget.vehicle.ownerName ?? '';
      _idCardNumberController.text = widget.vehicle.idCardNumber ?? '';
      _contactNumberController.text = widget.vehicle.contactNumber ?? '';
      _engineNumberController.text = widget.vehicle.engineNumber ?? '';
      _frameNumberController.text = widget.vehicle.frameNumber ?? '';
      _vehicleColorController.text = widget.vehicle.vehicleColor ?? '';
      _firstRegistrationDateController.text =
          formatDate(widget.vehicle.firstRegistrationDate);
      _currentStatusController.text = widget.vehicle.currentStatus ?? '';
    });
  }

  @override
  void dispose() {
    _licensePlateController.dispose();
    _vehicleTypeController.dispose();
    _ownerNameController.dispose();
    _idCardNumberController.dispose();
    _contactNumberController.dispose();
    _engineNumberController.dispose();
    _frameNumberController.dispose();
    _vehicleColorController.dispose();
    _firstRegistrationDateController.dispose();
    _currentStatusController.dispose();
    super.dispose();
  }

  Future<void> _submitVehicle() async {
    if (!_formKey.currentState!.validate()) return;
    final newLicensePlate = '黑A${_licensePlateController.text.trim()}';
    if (!isValidLicensePlate(newLicensePlate)) {
      _showSnackBar('车牌号格式无效，请输入有效车牌号（例如：黑A12345）', isError: true);
      return;
    }
    setState(() => _isLoading = true);
    try {
      if (await ensureFreshJwt() == null) return;
      if (newLicensePlate != widget.vehicle.licensePlate &&
          await vehicleController.existsLicensePlate(newLicensePlate)) {
        _showSnackBar('车牌号已存在，请使用其他车牌号', isError: true);
        return;
      }
      final idCardNumber = _idCardNumberController.text.trim();
      if (!isValidIdCardNumber(idCardNumber)) {
        _showSnackBar('身份证号码格式无效，请输入有效的15或18位身份证号码', isError: true);
        return;
      }
      final vehiclePayload = {
        'vehicleId': widget.vehicle.vehicleId,
        'licensePlate': newLicensePlate,
        'vehicleType': _vehicleTypeController.text.trim(),
        'ownerName': _ownerNameController.text.trim(),
        'idCardNumber': idCardNumber,
        'contactNumber': _contactNumberController.text.trim().isEmpty
            ? null
            : _contactNumberController.text.trim(),
        'engineNumber': _engineNumberController.text.trim().isEmpty
            ? null
            : _engineNumberController.text.trim(),
        'frameNumber': _frameNumberController.text.trim().isEmpty
            ? null
            : _frameNumberController.text.trim(),
        'vehicleColor': _vehicleColorController.text.trim().isEmpty
            ? null
            : _vehicleColorController.text.trim(),
        'firstRegistrationDate': _firstRegistrationDateController.text.isEmpty
            ? null
            : '${_firstRegistrationDateController.text.trim()}T00:00:00.000',
        'currentStatus': _currentStatusController.text.trim().isEmpty
            ? 'Active'
            : _currentStatusController.text.trim(),
      };
      final updated = await vehicleController.updateVehicle(
        vehicleId: widget.vehicle.vehicleId!,
        vehicle: VehicleInformation.fromJson(vehiclePayload),
      );
      if (!updated) {
        throw Exception(vehicleController.errorMessage.value);
      }
      _showSnackBar('更新车辆成功！');
      if (mounted) Navigator.pop(context, true);
    } catch (e) {
      _showSnackBar('更新车辆失败: $e', isError: true);
    } finally {
      if (mounted) setState(() => _isLoading = false);
    }
  }

  void _showSnackBar(String message, {bool isError = false}) {
    if (!mounted) return;
    showManagerBusinessToast(context, message: message, isError: isError);
  }

  Future<void> _pickDate() async {
    final pickedDate = await showDatePicker(
      context: context,
      initialDate: widget.vehicle.firstRegistrationDate ?? DateTime.now(),
      firstDate: DateTime(1900),
      lastDate: DateTime.now(),
      builder: (context, child) => Theme(
        data: controller.currentBodyTheme.value.copyWith(
          colorScheme: controller.currentBodyTheme.value.colorScheme.copyWith(
            primary: controller.currentBodyTheme.value.colorScheme.primary,
            onPrimary: controller.currentBodyTheme.value.colorScheme.onPrimary,
          ),
        ),
        child: child!,
      ),
    );
    if (pickedDate != null && mounted) {
      setState(
          () => _firstRegistrationDateController.text = formatDate(pickedDate));
    }
  }

  Widget _buildTextField(
      String label, TextEditingController controller, ThemeData themeData,
      {TextInputType? keyboardType,
      bool readOnly = false,
      VoidCallback? onTap,
      bool required = false,
      String? prefix,
      int? maxLength,
      String? Function(String?)? validator}) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 6.0),
      child: AppTextFormField(
        label: label,
        controller: controller,
        helperText: label == '车牌号'
            ? '请输入车牌号后缀，例如：12345'
            : label == '身份证号码'
                ? '请输入15或18位身份证号码'
                : label == '联系电话'
                    ? '请输入11位手机号码'
                    : null,
        hintText: readOnly && label == '身份证号码' ? '请在用户信息管理中修改身份证号码' : null,
        prefixText: prefix,
        suffix: readOnly && label == '首次录入车牌号的日期'
            ? Icon(Icons.calendar_today,
                size: 18, color: themeData.colorScheme.primary)
            : null,
        keyboardType: keyboardType,
        readOnly: readOnly,
        onTap: onTap,
        maxLength: maxLength,
        validator: validator ??
            (value) {
              final trimmedValue = value?.trim() ?? '';
              if (required && trimmedValue.isEmpty) return '$label不能为空';
              if (label == '车牌号' && trimmedValue.isNotEmpty) {
                final fullPlate = '黑A$trimmedValue';
                if (fullPlate.length > 20) return '车牌号不能超过20个字符';
                if (!isValidLicensePlate(fullPlate)) {
                  return '车牌号格式无效（例如：黑A12345）';
                }
              }
              if (label == '车辆类型' && trimmedValue.length > 50) {
                return '车辆类型不能超过50个字符';
              }
              if (label == '车主姓名' && trimmedValue.length > 100) {
                return '车主姓名不能超过100个字符';
              }
              if (label == '身份证号码') {
                if (trimmedValue.isEmpty) return '身份证号码不能为空';
                if (trimmedValue.length > 18) {
                  return '身份证号码不能超过18个字符';
                }
                if (!isValidIdCardNumber(trimmedValue)) {
                  return '身份证号码格式无效';
                }
              }
              if (label == '联系电话' && trimmedValue.isNotEmpty) {
                if (trimmedValue.length > 20) return '联系电话不能超过20个字符';
                if (!isValidPhoneNumber(trimmedValue)) {
                  return '请输入有效的11位手机号码';
                }
              }
              if (label == '发动机号' && trimmedValue.length > 50) {
                return '发动机号不能超过50个字符';
              }
              if (label == '车架号' && trimmedValue.length > 50) {
                return '车架号不能超过50个字符';
              }
              if (label == '车身颜色' && trimmedValue.length > 50) {
                return '车身颜色不能超过50个字符';
              }
              if (label == '首次录入车牌号的日期' && trimmedValue.isNotEmpty) {
                final date = DateTime.tryParse('$trimmedValue 00:00:00.000');
                if (date == null) return '无效的日期格式';
                if (date.isAfter(DateTime.now())) {
                  return '首次录入日期不能晚于当前日期';
                }
              }
              if (label == '当前状态' && trimmedValue.length > 50) {
                return '当前状态不能超过50个字符';
              }
              return null;
            },
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    return Obx(() {
      final themeData = controller.currentBodyTheme.value;
      return DashboardPageTemplate(
        theme: themeData,
        title: '编辑车辆信息',
        reading: true,
        pageType: DashboardPageType.manager,
        bodyIsScrollable: true,
        padding: EdgeInsets.zero,
        body: Padding(
          padding: const EdgeInsets.all(16.0),
          child: _isLoading
              ? const LoadingView()
              : Form(
                  key: _formKey,
                  child: Column(
                    children: [
                      Expanded(
                        child: SingleChildScrollView(
                    child: Column(
                      children: [
                        DashboardPanel(
                          padding: const EdgeInsets.all(16.0),
                          child: Column(
                              children: [
                                _buildTextField(
                                    '车牌号', _licensePlateController, themeData,
                                    required: true,
                                    prefix: '黑A',
                                    maxLength: 17),
                                _buildTextField(
                                    '车辆类型', _vehicleTypeController, themeData,
                                    required: true, maxLength: 50),
                                _buildTextField(
                                    '车主姓名', _ownerNameController, themeData,
                                    required: true, maxLength: 100),
                                _buildTextField(
                                    '身份证号码', _idCardNumberController, themeData,
                                    required: true,
                                    readOnly: true,
                                    keyboardType: TextInputType.number,
                                    maxLength: 18),
                                _buildTextField(
                                    '联系电话', _contactNumberController, themeData,
                                    keyboardType: TextInputType.phone,
                                    maxLength: 20),
                                _buildTextField(
                                    '发动机号', _engineNumberController, themeData,
                                    maxLength: 50),
                                _buildTextField(
                                    '车架号', _frameNumberController, themeData,
                                    maxLength: 50),
                                _buildTextField(
                                    '车身颜色', _vehicleColorController, themeData,
                                    maxLength: 50),
                                _buildTextField('首次录入车牌号的日期',
                                    _firstRegistrationDateController, themeData,
                                    readOnly: true, onTap: _pickDate),
                                _buildTextField(
                                    '当前状态', _currentStatusController, themeData,
                                    maxLength: 50),
                              ],
                            ),
                        ),
                        
                      ],
                    ),
                  ),
                      ),
                      Align(
                        alignment: Alignment.centerRight,
                        child: ElevatedButton(
                          onPressed: _submitVehicle,
                          style: ElevatedButton.styleFrom(
                            backgroundColor: themeData.colorScheme.primary,
                            foregroundColor: themeData.colorScheme.onPrimary,
                            shape: RoundedRectangleBorder(
                                borderRadius: BorderRadius.circular(8)),
                            padding: const EdgeInsets.symmetric(
                                vertical: 14.0, horizontal: 20.0),
                            textStyle: themeData.textTheme.labelLarge
                                ?.copyWith(fontWeight: FontWeight.w800),
                          ),
                          child: const Text('保存'),
                        ),
                      ),
                    ],
                  ),
                ),
        ),
      );
    });
  }
}

class VehicleDetailPage extends StatefulWidget {
  final VehicleInformation vehicle;

  const VehicleDetailPage({super.key, required this.vehicle});

  @override
  State<VehicleDetailPage> createState() => _VehicleDetailPageState();
}

class _VehicleDetailPageState extends State<VehicleDetailPage>
    with PageAuthMixin {
  final VehicleController vehicleController = Get.find<VehicleController>();
  bool _isLoading = false;
  bool _isEditable = false;
  String _errorMessage = '';
  final ManagerDashboardController controller =
      Get.find<ManagerDashboardController>();

  @override
  void initState() {
    super.initState();
    _initialize();
  }

  VehicleInformation get _vehicle => vehicleController.vehicles.firstWhere(
      (vehicle) => vehicle.vehicleId == widget.vehicle.vehicleId,
      orElse: () => widget.vehicle);

  Future<void> _initialize() async {
    setState(() => _isLoading = true);
    try {
      if (await ensureFreshJwt() == null) return;
      final profile = await Get.find<UserProfileService>().getProfile();
      final name = profile.driverName ?? profile.displayName ?? profile.username;
      if (!mounted) return;
      setState(() => _isEditable = RoleUtils.canManageBusiness(profile.roles) ||
          name == _vehicle.ownerName);
    } catch (error) {
      if (mounted) setState(() => _errorMessage = authErrorMessage(error));
    } finally {
      if (mounted) setState(() => _isLoading = false);
    }
  }

  Future<void> _deleteVehicle(int vehicleId) async {
    setState(() => _isLoading = true);
    try {
      if (await ensureFreshJwt() == null) return;
      final deleted = await vehicleController.deleteVehicle(vehicleId);
      if (!deleted) {
        throw Exception(vehicleController.errorMessage.value);
      }
      _showSnackBar('删除车辆成功！');
      if (mounted) Navigator.pop(context, true);
    } catch (e) {
      _showSnackBar('没有删除成功，请重试。', isError: true);
    } finally {
      if (mounted) setState(() => _isLoading = false);
    }
  }

  void _showSnackBar(String message, {bool isError = false}) {
    if (!mounted) return;
    showManagerBusinessToast(context, message: message, isError: isError);
  }

  Widget _buildDetailRow(String label, String value, ThemeData themeData) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 8.0),
      child: Row(
        crossAxisAlignment: CrossAxisAlignment.start,
        children: [
          Text('$label: ',
              style: themeData.textTheme.bodyLarge?.copyWith(
                  fontWeight: FontWeight.w800,
                  color: themeData.colorScheme.onSurface)),
          Expanded(
              child: Text(value,
                  style: themeData.textTheme.bodyMedium?.copyWith(
                      color: themeData.colorScheme.onSurfaceVariant))),
        ],
      ),
    );
  }

  Future<void> _showDeleteConfirmationDialog(
      Future<void> Function() onConfirm) async {
    final confirmed = await AppDialog.showConfirmDelete(
      context,
      itemName: '该车辆信息',
      extraWarning: '此操作不可撤销。',
    );
    if (confirmed == true) {
      await onConfirm();
    }
  }

  @override
  Widget build(BuildContext context) {
    return Obx(() {
      final themeData = controller.currentBodyTheme.value;
      if (_errorMessage.isNotEmpty) {
        return DashboardPageTemplate(
          theme: themeData,
          title: '车辆详情',
          pageType: DashboardPageType.manager,
          bodyIsScrollable: true,
          padding: EdgeInsets.zero,
          body: ErrorStateView(
            message: _errorMessage,
            actionLabel: '前往登录',
            onRetry: _errorMessage.contains('登录')
                ? () => Navigator.pushReplacementNamed(context, '/login')
                : null,
          ),
        );
      }

      return DashboardPageTemplate(
        theme: themeData,
        title: '车辆详情',
        pageType: DashboardPageType.manager,
        bodyIsScrollable: true,
        padding: EdgeInsets.zero,
        actions: [
          if (_isEditable) ...[
            DashboardPageBarAction(
              icon: Icons.edit,
              onPressed: () {
                Navigator.push(
                        context,
                        MaterialPageRoute(
                            builder: (context) =>
                                EditVehiclePage(vehicle: _vehicle)))
                    .then((value) {
                  if (value == true && mounted) {
                    Navigator.pop(context, true);
                  }
                });
              },
              tooltip: '编辑车辆信息',
            ),
            DashboardPageBarAction(
              icon: Icons.delete,
              color: themeData.colorScheme.error,
              onPressed: () {
                final vehicleId = _vehicle.vehicleId;
                if (vehicleId == null) {
                  _showSnackBar('车辆ID为空，无法删除', isError: true);
                  return;
                }
                _showDeleteConfirmationDialog(() => _deleteVehicle(vehicleId));
              },
              tooltip: '删除车辆',
            ),
          ],
        ],
        body: _isLoading
            ? const LoadingView()
            : Padding(
                padding: const EdgeInsets.all(16.0),
                child: DashboardPanel(
                  padding: const EdgeInsets.all(16.0),
                  child: SingleChildScrollView(
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.start,
                        children: [
                          _buildDetailRow('车辆类型',
                              _vehicle.vehicleType ?? '未知类型', themeData),
                          _buildDetailRow('车牌号',
                              _vehicle.licensePlate ?? '未知车牌', themeData),
                          _buildDetailRow('车主姓名',
                              _vehicle.ownerName ?? '未知车主', themeData),
                          _buildDetailRow('车辆状态',
                              _vehicle.currentStatus ?? '无', themeData),
                          _buildDetailRow('身份证号码',
                              _vehicle.idCardNumber ?? '无', themeData),
                          _buildDetailRow('联系电话',
                              _vehicle.contactNumber ?? '无', themeData),
                          _buildDetailRow('发动机号',
                              _vehicle.engineNumber ?? '无', themeData),
                          _buildDetailRow('车架号',
                              _vehicle.frameNumber ?? '无', themeData),
                          _buildDetailRow('车身颜色',
                              _vehicle.vehicleColor ?? '无', themeData),
                          _buildDetailRow(
                              '首次录入车牌号的日期',
                              formatDate(_vehicle.firstRegistrationDate),
                              themeData),
                        ],
                      ),
                    ),
                ),
              ),
      );
    });
  }
}
