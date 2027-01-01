import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/core/auth/user_profile.dart';
import 'package:final_assignment_front/features/api/appeal_management_controller_api.dart';
import 'package:final_assignment_front/features/api/fine_information_controller_api.dart';
import 'package:final_assignment_front/features/api/progress_item_controller_api.dart';
import 'package:final_assignment_front/features/model/progress_item.dart';
import 'package:final_assignment_front/features/dashboard/controllers/fine_records_controller.dart';
import 'package:final_assignment_front/utils/helpers/app_helpers.dart';
import 'package:final_assignment_front/utils/workflow_permissions.dart';
import 'package:material_ui/material_ui.dart';
import 'package:get/get.dart';

class DriverHomeCounts extends StatefulWidget {
  const DriverHomeCounts({super.key, required this.onOpen, this.fineApi, this.appealApi, this.progressApi});

  final void Function(String route) onOpen;
  final FineInformationControllerApi? fineApi;
  final AppealManagementControllerApi? appealApi;
  final ProgressControllerApi? progressApi;

  @override
  State<DriverHomeCounts> createState() => _DriverHomeCountsState();
}

class _DriverHomeCountsState extends State<DriverHomeCounts> {
  bool _loading = true;
  String? _error;
  String _unpaid = '-';
  String _appeals = '-';
  String _messages = '-';

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    setState(() {
      _loading = true;
      _error = null;
    });
    var failed = false;
    var unpaid = '-';
    var appeals = '-';
    var messages = '-';
    late final UserProfile profile;
    try {
      profile = await Get.find<UserProfileService>().getProfile();
    } catch (_) {
      if (!mounted) return;
      setState(() {
        _loading = false;
        _unpaid = '-';
        _appeals = '-';
        _messages = '-';
        _error = '首页资料暂时无法加载，请重试。';
      });
      return;
    }
    try {
      final driverId = profile.driverId;
      if (driverId == null) {
        throw StateError('missing driver id');
      }
      final api = widget.fineApi ?? FineInformationControllerApi();
      await api.initializeWithJwt();
      final fines = (await FineRecordsController(Get.find<UserProfileService>(), api).load()).records;
      unpaid = fines.where((fine) => canPay(fine.paymentStatus ?? fine.status)).length.toString();
    } catch (_) {
      failed = true;
    }
    try {
      final api = widget.appealApi ?? AppealManagementControllerApi();
      await api.initializeWithJwt();
      final rows = await api.listMyAppealsPaged();
      appeals = rows.where((row) {
        final status = AppealProcessStatus.fromCode(row.processStatus ?? row.acceptanceStatus);
        return status != AppealProcessStatus.approved &&
            status != AppealProcessStatus.rejected && status != AppealProcessStatus.withdrawn;
      }).length.toString();
    } catch (_) {
      failed = true;
    }
    try {
      final api = widget.progressApi ?? ProgressControllerApi();
      await api.initializeWithJwt();
      final rows = await api.listProgressItemsByUsername(username: profile.username);
      messages = rows.where((row) => ProgressItem.isOpenStatus(row.status)).length.toString();
    } catch (_) {
      failed = true;
    }
    if (!mounted) return;
    setState(() {
      _loading = false;
      _unpaid = unpaid;
      _appeals = appeals;
      _messages = messages;
      _error = failed ? '部分首页数字没有加载成功，可以重试。' : null;
    });
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return Column(
      crossAxisAlignment: CrossAxisAlignment.start,
      children: [
        Wrap(
          spacing: 12,
          runSpacing: 12,
          children: [
            _CountCard(label: '待缴费', value: _loading ? '-' : _unpaid, onTap: () => widget.onOpen('/fineInformation')),
            _CountCard(label: '处理中申诉', value: _loading ? '-' : _appeals, onTap: () => widget.onOpen('/userAppeal')),
            _CountCard(label: '未读消息', value: _loading ? '-' : _messages, onTap: () => widget.onOpen('/onlineProcessingProgress')),
          ],
        ),
        if (_error != null) ...[
          const SizedBox(height: 8),
          Text(_error!, style: theme.textTheme.bodySmall),
          TextButton(onPressed: _load, child: const Text('重试')),
        ],
      ],
    );
  }
}

class _CountCard extends StatelessWidget {
  const _CountCard({required this.label, required this.value, required this.onTap});

  final String label;
  final String value;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    return SizedBox(
      width: 180,
      child: OutlinedButton(
        onPressed: onTap,
        child: Column(
          crossAxisAlignment: CrossAxisAlignment.start,
          children: [
            Text(label, style: theme.textTheme.bodyMedium),
            Text(value, style: theme.textTheme.headlineSmall),
          ],
        ),
      ),
    );
  }
}
