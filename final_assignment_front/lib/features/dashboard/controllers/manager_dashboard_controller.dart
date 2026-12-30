import 'dart:async';
import 'package:final_assignment_front/core/utils/app_logger.dart';
import 'package:final_assignment_front/core/auth/user_profile.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/core/theme/theme_controller.dart';
import 'package:final_assignment_front/core/auth/role_utils.dart';
import 'package:final_assignment_front/config/navigation/shell_arguments.dart';
import 'package:final_assignment_front/config/navigation/shell_navigation.dart';
import 'package:final_assignment_front/config/routes/app_routes.dart';
import 'package:final_assignment_front/features/dashboard/views/shared/widgets/guide_controller.dart';
import 'package:final_assignment_front/config/themes/app_theme.dart';
import 'package:final_assignment_front/constants/app_constants.dart';
import 'package:final_assignment_front/features/api/offense_information_controller_api.dart';
import 'package:final_assignment_front/features/api/role_management_controller_api.dart';
import 'package:final_assignment_front/features/dashboard/models/profile.dart';
import 'package:final_assignment_front/features/model/offense_information.dart';
import 'package:final_assignment_front/shared/utils/error_handler.dart';
import 'package:final_assignment_front/utils/components/case_card.dart';
import 'package:final_assignment_front/utils/components/project_card.dart';
import 'package:final_assignment_front/utils/helpers/app_helpers.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter/rendering.dart';
import 'package:get/get.dart';
import 'package:shared_preferences/shared_preferences.dart';
import 'package:final_assignment_front/shared/utils/navigation_helper.dart';

class ManagerDashboardController extends GetxController {
  final caseCardDataList = <CaseCardData>[].obs;
  var selectedStyle = 'Basic'.obs;
  final activeNavRoute = 'homePage'.obs;
  String? _consumedShellArgsSignature;
  bool _shellArgsReady = false;
  bool sidebarDefaultApplied = false;
  final currentTheme = 'Light'.obs;
  final Rx<ThemeData> currentBodyTheme = AppTheme.basicLight.obs;
  final selectedCaseType = CaseType.caseManagement.obs;
  final isShowingSidebarContent = false.obs;
  final isScrollingDown = false.obs;
  final isDesktop = false.obs;
  final isSidebarOpen = false.obs;
  final isSidebarCollapsed = false.obs;
  final selectedPage = Rx<Widget?>(null);
  final isChatExpanded = false.obs;
  final focusAppearance = false.obs;
  final Rx<Profile?> currentUser = Rx<Profile?>(null);
  final offensesFuture = Rx<Future<List<OffenseInformation>>>(Future.value([]));
  final RxString currentDriverName = ''.obs;
  final RxString currentEmail = ''.obs;
  final RxString currentRole = 'USER'.obs;
  final RxString errorMessage = ''.obs;
  final RxBool _refreshPersonalPage = false.obs;
  final offenseApi = OffenseInformationControllerApi();
  final roleApi = RoleManagementControllerApi();
  Widget? Function(String routeName)? pageResolver;
  Worker? _profileWorker;
  Worker? _sessionWorker;
  int _identityRevision = 0;

  @override
  void onInit() {
    super.onInit();
    _initializeCaseCardData();
    if (Get.isRegistered<UserProfileService>()) {
      final profiles = Get.find<UserProfileService>();
      _sessionWorker = ever(profiles.sessionRevision, (_) => _resetAccountState());
      _profileWorker = ever<UserProfile?>(profiles.profile, (profile) {
        _identityRevision++;
        if (profile != null) _applyProfile(profile);
      });
      final profile = profiles.profile.value;
      if (profile != null) _applyProfile(profile);
    }
    WidgetsBinding.instance.addPostFrameCallback((_) {
      _loadUserFromPrefs();
      _loadTheme();
    });
  }

  Future<void> _loadTheme() async {
    final prefs = await SharedPreferences.getInstance();
    final storedStyle = prefs.getString('selectedStyle');
    if (storedStyle != null &&
        const {'Basic', 'Traffic', 'Ionic', 'Material'}.contains(storedStyle)) {
      selectedStyle.value = storedStyle;
    }
    final themeKey = 'dashboardTheme_${selectedStyle.value}';
    final storedTheme = prefs.getString(themeKey);
    final sharedDarkMode = prefs.getBool('isDarkMode');
    if (sharedDarkMode != null) {
      currentTheme.value = sharedDarkMode ? 'Dark' : 'Light';
    } else if (storedTheme != null) {
      currentTheme.value = storedTheme;
    } else {
      final systemBrightness =
          WidgetsBinding.instance.platformDispatcher.platformBrightness;
      currentTheme.value =
          systemBrightness == Brightness.dark ? 'Dark' : 'Light';
    }
    _applyTheme();
    await prefs.setBool('isDarkMode', currentTheme.value == 'Dark');
    await prefs.setString(themeKey, currentTheme.value);
  }

  void loadAdminData() {
    offensesFuture.value = _fetchAllOffenses();
  }

  Future<void> _loadUserFromPrefs() async {
    final revision = _identityRevision;
    try {
      final profile = await Get.find<UserProfileService>().getProfile();
      if (revision != _identityRevision || isClosed) return;
      _applyProfile(profile);
    } catch (error) {
      if (revision != _identityRevision || isClosed) return;
      errorMessage.value = ErrorHandler.extractMessage(error);
    }
  }

  void _applyProfile(UserProfile profile) {
    currentRole.value = RoleUtils.preferredRole(profile.roles);
    if (!RoleUtils.canAccessStaffDashboard(profile.roles)) {
      _resetAccountState();
      return;
    }
    updateCurrentUser(profile.displayName ?? profile.username, profile.email ?? profile.username);
    _shellArgsReady = true;
    consumeShellArguments();
  }

  void _resetAccountState() {
    _identityRevision++;
    currentUser.value = null;
    currentDriverName.value = '';
    currentEmail.value = '';
    currentRole.value = 'USER';
    errorMessage.value = '';
    offensesFuture.value = Future.value([]);
    _shellArgsReady = false;
    _consumedShellArgsSignature = null;
    isChatExpanded.value = false;
    exitSidebarContent();
  }

  Future<void> _validateTokenAndRole() async {
    try {
      final profile = await Get.find<UserProfileService>().getProfile();
      if (!RoleUtils.canAccessStaffDashboard(profile.roles)) {
        throw Exception('Manager role is required');
      }
    } catch (e) {
      ErrorHandler.showError(e, fallbackMessage: '令牌验证失败，请重新登录');
      _redirectToLogin();
      rethrow;
    }
  }

  void updateCurrentUser(String name, String email) {
    currentDriverName.value = name;
    currentEmail.value = email;
    currentUser.value = Profile(
      photo:
          currentUser.value?.photo ?? const AssetImage(ImageRasterPath.avatar1),
      name: name,
      email: email,
    );
    AppLogger.debug(
        'ManagerDashboardController updated - Name: $name, Email: $email');
  }

  Profile get currentProfile =>
      currentUser.value ??
      const Profile(
        photo: AssetImage(ImageRasterPath.avatar1),
        name: "Guest",
        email: "guest@example.com",
      );

  bool get isSuperAdmin => RoleUtils.isSuperAdminRole(currentRole.value);

  bool get isBusinessAdmin => RoleUtils.isAdminRole(currentRole.value);

  bool get isAppealReviewer => currentRole.value == 'APPEAL_REVIEWER';

  String get roleDisplayName => isSuperAdmin ? '超级管理员端' : isAppealReviewer ? '申诉审核员' : '管理端';

  void toggleSidebar() => isSidebarOpen.value = !isSidebarOpen.value;

  void toggleSidebarCollapsed() =>
      isSidebarCollapsed.value = !isSidebarCollapsed.value;

  void toggleBodyTheme() {
    final newMode = currentTheme.value == 'Light' ? 'Dark' : 'Light';
    currentTheme.value = newMode;
    _applyTheme();
    SharedPreferences.getInstance().then((prefs) {
      prefs.setBool('isDarkMode', newMode == 'Dark');
      prefs.setString('dashboardTheme_${selectedStyle.value}', newMode);
    });
  }

  Future<void> setDashboardTheme(String style, String mode) async {
    selectedStyle.value = style;
    currentTheme.value = mode;
    _applyTheme();
    final prefs = await SharedPreferences.getInstance();
    await prefs.setBool('isDarkMode', mode == 'Dark');
    await prefs.setString('selectedStyle', style);
    await prefs.setString('dashboardTheme_$style', mode);
  }

  void toggleChat() => isChatExpanded.value = !isChatExpanded.value;

  void _applyTheme() {
    String theme = selectedStyle.value;
    ThemeData baseTheme = theme == 'Material'
        ? (currentTheme.value == 'Light'
            ? AppTheme.materialLightTheme
            : AppTheme.materialDarkTheme)
        : (theme == 'Ionic'
            ? (currentTheme.value == 'Light'
                ? AppTheme.ionicLightTheme
                : AppTheme.ionicDarkTheme)
            : (currentTheme.value == 'Light'
                ? AppTheme.basicLight
                : AppTheme.basicDark));

    String? fontFamily;

    currentBodyTheme.value = baseTheme.copyWith(
      textTheme: baseTheme.textTheme.copyWith(
        labelLarge: baseTheme.textTheme.labelLarge?.copyWith(
          fontFamily: fontFamily,
          fontSize: 16.0,
          fontWeight: FontWeight.normal,
          color: baseTheme.colorScheme.onPrimary,
        ),
        bodyLarge: baseTheme.textTheme.bodyLarge?.copyWith(
          fontFamily: fontFamily,
          fontSize: 16.0,
          color: baseTheme.colorScheme.onSurface,
        ),
        bodyMedium: baseTheme.textTheme.bodyMedium?.copyWith(
          fontFamily: fontFamily,
          fontSize: 14.0,
          color: baseTheme.colorScheme.onSurface.withValues(alpha: 0.7),
        ),
      ),
      elevatedButtonTheme: ElevatedButtonThemeData(
        style: ElevatedButton.styleFrom(
          backgroundColor: baseTheme.colorScheme.primary,
          foregroundColor: baseTheme.colorScheme.onPrimary,
          elevation: 0,
          shadowColor: Colors.transparent,
          shape:
              RoundedRectangleBorder(borderRadius: BorderRadius.circular(8.0)),
          textStyle: TextStyle(
            fontFamily: fontFamily,
            fontSize: 16.0,
            fontWeight: FontWeight.normal,
            color: baseTheme.colorScheme.onPrimary,
          ),
        ),
      ),
    );

    Get.find<ThemeController>().updateTheme(currentBodyTheme.value);
    _persistThemeSelection();
  }

  void _persistThemeSelection() {
    SharedPreferences.getInstance().then((prefs) {
      prefs.setBool('isDarkMode', currentTheme.value == 'Dark');
      prefs.setString(
          'dashboardTheme_${selectedStyle.value}', currentTheme.value);
    });
  }

  void triggerPersonalPageRefresh() {
    exitSidebarContent();
  }

  void openDrawer() => isSidebarOpen.value = true;

  void closeSidebar() => isDesktop.value ? isSidebarOpen.value = false : null;

  void onCaseTypeSelected(CaseType selectedType) =>
      selectedCaseType.value = selectedType;

  List<CaseCardData> getCaseByType(CaseType type) =>
      caseCardDataList.where((task) => task.type == type).toList();

  void navigateToPage(String routeName) {
    final mapped = mapLegacyRoute(routeName);
    if (mapped.guide != null) {
      GuideController.open(mapped.guide!);
    } else {
      GuideController.close();
    }
    if (mapped.openChat) isChatExpanded.value = true;
    if (mapped.preservePage) return;
    if (mapped.section == 'appearance') focusAppearance.value = true;
    if (mapped.home || mapped.route == 'homePage') {
      exitSidebarContent();
      return;
    }
    if (!shellAllowsManagerRoute(mapped.route, currentRole.value)) {
      return;
    }
    AppLogger.debug('导航至: ${mapped.route}');
    activeNavRoute.value = mapped.route;
    ShellSession.rememberManager(mapped.route);
    selectedPage.value = pageResolver?.call(mapped.route);
    isShowingSidebarContent.value = true;
  }

  /// 是否还有未消费的外壳参数（路由切换后带入了新的 page/section/guide）。
  bool get hasUnconsumedShellArguments =>
      _shellArgsReady &&
      ShellArguments.from(Get.arguments).signature !=
          _consumedShellArgsSignature;

  /// 消费外壳参数；同一份参数只会被消费一次，新的跳转总能生效。
  bool consumeShellArguments() {
    if (!_shellArgsReady) return false;
    final shell = ShellArguments.from(Get.arguments);
    if (shell.signature == _consumedShellArgsSignature) return false;
    _consumedShellArgsSignature = shell.signature;
    _applyShellArguments(shell);
    return true;
  }

  void _applyShellArguments(ShellArguments shell) {
    final guide = shell.effectiveGuide();
    final page = shell.effectivePage();
    if (shell.openChat) isChatExpanded.value = true;
    if (shell.section == 'appearance' ||
        Uri.base.queryParameters['section'] == 'appearance') {
      focusAppearance.value = true;
    }
    if (page != null && page.isNotEmpty && page != 'homePage') {
      navigateToPage(page);
    }
    if (guide != null && guide.isNotEmpty) GuideController.open(guide);
  }

  void exitSidebarContent() {
    AppLogger.debug('退出侧边栏内容');
    activeNavRoute.value = 'homePage';
    ShellSession.rememberManager('homePage');
    isShowingSidebarContent.value = false;
    selectedPage.value = null;
  }

  Widget buildSelectedPageContent() =>
      Obx(() => selectedPage.value ?? const SizedBox.shrink());

  ProjectCardData getSelectedProject() => ProjectCardData(
        percent: .3,
        projectImage: const AssetImage(ImageRasterPath.logo4),
        projectName: "交通违法行为处理管理系统",
        releaseTime: DateTime.now(),
      );

  List<ProjectCardData> getActiveProject() => [];

  List<ImageProvider<Object>> getMember() => const [
        AssetImage(ImageRasterPath.avatar1),
        AssetImage(ImageRasterPath.avatar2),
        AssetImage(ImageRasterPath.avatar3),
        AssetImage(ImageRasterPath.avatar4),
        AssetImage(ImageRasterPath.avatar5),
        AssetImage(ImageRasterPath.avatar6),
      ];

  Future<Map<String, int>> getOffenseTypeDistribution() async {
    try {
      final offenses = await offensesFuture.value;
      final Map<String, int> typeCountMap = {};
      for (var o in offenses) {
        final type = o.offenseType ?? 'Unknown Type';
        typeCountMap[type] = (typeCountMap[type] ?? 0) + 1;
      }
      return typeCountMap;
    } catch (e) {
      errorMessage.value = ErrorHandler.extractMessage(e);
      rethrow;
    }
  }

  Future<List<OffenseInformation>> _fetchAllOffenses() async {
    final revision = _identityRevision;
    try {
      await _validateTokenAndRole();
      if (revision != _identityRevision || isClosed) return [];
      final offenses = await offenseApi.listOffenses();
      return revision == _identityRevision && !isClosed ? offenses : [];
    } catch (e) {
      if (revision != _identityRevision || isClosed) return [];
      errorMessage.value = ErrorHandler.extractMessage(e);
      rethrow;
    }
  }

  void _redirectToLogin() {
    NavigationHelper.offAllNamed(Routes.login);
  }

  void updateScrollDirection(ScrollController scrollController) {
    scrollController.addListener(() {
      isScrollingDown.value = scrollController.position.userScrollDirection ==
          ScrollDirection.reverse;
    });
  }

  void _initializeCaseCardData() {
    caseCardDataList.addAll([
      const CaseCardData(
        title: '待办任务 1',
        dueDay: 5,
        totalComments: 10,
        totalContributors: 3,
        type: CaseType.caseManagement,
        profilContributors: [],
      ),
      const CaseCardData(
        title: '进行中任务 1',
        dueDay: 10,
        totalComments: 5,
        totalContributors: 2,
        type: CaseType.caseSearch,
        profilContributors: [],
      ),
      const CaseCardData(
        title: '已完成任务 1',
        dueDay: -2,
        totalComments: 3,
        totalContributors: 1,
        type: CaseType.caseAppeal,
        profilContributors: [],
      ),
    ]);
  }

  void setSelectedStyle(String style) {
    selectedStyle.value = style;
    _loadTheme();
  }

  @override
  void onClose() {
    _identityRevision++;
    _profileWorker?.dispose();
    _sessionWorker?.dispose();
    ShellSession.rememberManager(activeNavRoute.value);
    super.onClose();
  }

  RxBool get refreshPersonalPage => _refreshPersonalPage;
}
