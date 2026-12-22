import 'package:final_assignment_front/core/utils/app_logger.dart';
import 'package:final_assignment_front/shared/eva_icons_compat.dart';
import 'package:final_assignment_front/features/dashboard/models/profile.dart';
import 'package:final_assignment_front/features/dashboard/controllers/user_dashboard_screen_controller.dart';
import 'package:final_assignment_front/features/dashboard/controllers/manager_dashboard_controller.dart';
import 'package:material_ui/material_ui.dart';
import 'package:get/get.dart';

class ProfilTile extends StatelessWidget {
  final Profile data;
  final VoidCallback onPressedNotification;
  final dynamic
      controller; // Can be either UserDashboardController or ManagerDashboardController

  const ProfilTile({
    super.key,
    required this.data,
    required this.onPressedNotification,
    required this.controller,
  });

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final scheme = theme.colorScheme;
    final dark = theme.brightness == Brightness.dark;
    final Color backgroundColor =
        scheme.surface.withValues(alpha: dark ? 0.92 : 0.98);
    final Color shadowColor =
        theme.shadowColor.withValues(alpha: dark ? 0.18 : 0.08);
    final Color defaultTextColor = scheme.onSurface;
    final Color subtitleTextColor = scheme.onSurfaceVariant;
    final Color iconColor = scheme.onSurfaceVariant;

    return Obx(() {
      String displayName;
      String displayEmail;
      String displayPost;

      if (controller is UserDashboardController) {
        displayName = controller.currentDriverName.value.isNotEmpty
            ? controller.currentDriverName.value
            : data.name;
        displayEmail = controller.currentEmail.value.isNotEmpty
            ? controller.currentEmail.value
            : data.email;
        displayPost = '驾驶员端';
      } else if (controller is ManagerDashboardController) {
        displayName = controller.currentDriverName.value.isNotEmpty
            ? controller.currentDriverName.value
            : data.name;
        displayEmail = controller.currentEmail.value.isNotEmpty
            ? controller.currentEmail.value
            : data.email;
        displayPost = controller.roleDisplayName;
      } else {
        displayName = data.name;
        displayEmail = data.email;
        displayPost = '交通违法行为处理管理系统';
      }

      return AnimatedContainer(
        duration: const Duration(milliseconds: 300),
        margin: const EdgeInsets.symmetric(vertical: 6.0, horizontal: 12.0),
        decoration: BoxDecoration(
          color: backgroundColor,
          borderRadius: BorderRadius.circular(8),
          boxShadow: [
            BoxShadow(
              color: shadowColor,
              offset: const Offset(0, 3),
              blurRadius: 8,
              spreadRadius: 1,
            ),
          ],
        ),
        child: Material(
          color: Colors.transparent,
          child: ListTile(
          contentPadding:
              const EdgeInsets.symmetric(horizontal: 20.0, vertical: 16.0),
          leading: GestureDetector(
            onTap: () {
              AppLogger.debug("Avatar clicked for $displayName");
            },
            child: CircleAvatar(
              backgroundImage: data.photo,
              radius: 28,
              backgroundColor: scheme.surfaceContainerHighest
                  .withValues(alpha: dark ? 0.6 : 0.8),
            ),
          ),
          title: Row(
            children: [
              Flexible(
                child: Text(
                  displayName,
                  style: Theme.of(context).textTheme.titleLarge!.copyWith(
                        fontSize: 20,
                        fontWeight: FontWeight.w700,
                        color: defaultTextColor,
                        letterSpacing: 0,
                      ),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
              ),
              const SizedBox(width: 24),
              Expanded(
                child: Text(
                  displayPost,
                  style: Theme.of(context).textTheme.bodyMedium!.copyWith(
                        fontSize: 16,
                        fontWeight: FontWeight.w400,
                        color: subtitleTextColor,
                        letterSpacing: 0,
                      ),
                  maxLines: 1,
                  overflow: TextOverflow.ellipsis,
                ),
              ),
            ],
          ),
          subtitle: Text(
            displayEmail,
            style: Theme.of(context).textTheme.bodyMedium!.copyWith(
                  fontSize: 16,
                  color: subtitleTextColor,
                  fontWeight: FontWeight.w400,
                  letterSpacing: 0,
                ),
            maxLines: 1,
            overflow: TextOverflow.ellipsis,
          ),
          trailing: IconButton(
            onPressed: onPressedNotification,
            icon: Icon(
              EvaIcons.bellOutline,
              size: 26,
              color: iconColor,
            ),
            tooltip: "通知",
            splashRadius: 26,
            splashColor: Theme.of(context).primaryColor.withValues(alpha: 0.3),
            highlightColor: Colors.transparent,
          ),
          shape: RoundedRectangleBorder(
            borderRadius: BorderRadius.circular(8),
          ),
          onTap: () {
            AppLogger.debug("Profile tile tapped for $displayName");
          },
          ),
        ),
      );
    });
  }
}
