import 'package:final_assignment_front/core/auth/auth_service.dart';
import 'package:final_assignment_front/core/auth/role_utils.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/core/network/app_exception.dart';
import 'package:material_ui/material_ui.dart';
import 'package:get/get.dart';

/// Shared authentication and role-checking logic for dashboard pages.
///
/// Session recovery belongs to AuthService and current profile roles belong
/// to UserProfileService. The mixin never touches `setState` directly;
/// each page decides how to surface the failure (typically by setting its
/// `_errorMessage` and navigating away). Call [ensureFreshJwt] from a page
/// `State`'s init/fetch path; it returns the decoded token claims when the
/// caller may proceed, or `null` (after redirecting to login) when the
/// session is unrecoverable.
mixin PageAuthMixin<T extends StatefulWidget> on State<T> {
  /// Uses the central session policy and returns normalized identity claims.
  ///
  /// On an unrecoverable session the caller is redirected to the login
  /// route and `null` is returned; the page should `return` early.
  Future<Map<String, dynamic>?> ensureFreshJwt() async {
    final auth = Get.find<AuthService>();
    try {
      await auth.requireValidSession(redirectIfInvalid: true);
      final user = await auth.currentUser(refreshIfNeeded: false);
      if (user == null) return null;
      return {'sub': user.username, 'userId': user.userId, 'roles': user.roles};
    } on AppException catch (error) {
      if (error.type != AppErrorType.unauthorized) rethrow;
      return null;
    }
  }

  /// Convenience: validate the JWT then require [test] to pass on the
  /// caller's roles. Returns the roles when allowed, otherwise `null`
  /// (after redirecting when the session itself is gone).
  Future<List<String>?> requireRoles(
    bool Function(List<String> roles) test,
  ) async {
    final claims = await ensureFreshJwt();
    if (claims == null) return null;
    final profile = await Get.find<UserProfileService>().getProfile();
    final roles = RoleUtils.parseRoles(profile.roles);
    if (!test(roles)) return const [];
    return roles;
  }

  /// 管理端业务页面的准入校验：ADMIN 与 SUPER_ADMIN 都可以进入。
  ///
  /// 页面若按角色名精确相等来判定准入，SUPER_ADMIN 会被误判成"权限不足"，
  /// 而后端对同一批管理接口是放行超管的。
  Future<List<String>?> requireManagerRoles() {
    return requireRoles((roles) => RoleUtils.canManageBusiness(roles));
  }

  /// True when the current session's roles may enter management pages.
  Future<bool> currentIsAdmin() async {
    final roles = await requireManagerRoles();
    return roles != null && roles.isNotEmpty;
  }
}

/// Builds a redirect-friendly status surface for pages whose auth gate has
/// failed. Pages keep their own `_errorMessage` string; this helper turns a
/// caught error into a message consistent with the dashboard style.
String authErrorMessage(Object error) {
  if (error is AppException) {
    return switch (error.type) {
      AppErrorType.unauthorized => '登录已失效，请重新登录',
      AppErrorType.forbidden => '权限不足，无法访问该页面',
      _ => error.message,
    };
  }
  final text = error.toString();
  return text.startsWith('Exception: ') ? text.substring(11) : text;
}
