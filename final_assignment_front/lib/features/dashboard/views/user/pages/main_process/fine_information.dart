import 'package:final_assignment_front/core/utils/app_logger.dart';
import 'package:final_assignment_front/core/theme/app_colors.dart';
import 'dart:async';
import 'package:final_assignment_front/config/routes/app_routes.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:final_assignment_front/features/dashboard/controllers/fine_records_controller.dart';
import 'package:final_assignment_front/features/dashboard/controllers/fine_payment_code.dart';
import 'package:final_assignment_front/core/realtime/business_event_listener.dart';
import 'package:final_assignment_front/features/api/fine_information_controller_api.dart';
import 'package:final_assignment_front/features/dashboard/controllers/user_dashboard_screen_controller.dart';
import 'package:final_assignment_front/features/dashboard/views/shared/widgets/dashboard_page_template.dart';
import 'package:final_assignment_front/features/dashboard/views/shared/widgets/payment_status_chip.dart';
import 'package:final_assignment_front/features/dashboard/views/user/pages/main_process/user_business_page_chrome.dart';
import 'package:final_assignment_front/features/model/fine_information.dart';
import 'package:final_assignment_front/utils/helpers/app_helpers.dart';
import 'package:final_assignment_front/utils/workflow_permissions.dart';
import 'package:material_ui/material_ui.dart';
import 'package:final_assignment_front/features/dashboard/views/shared/widgets/guide_controller.dart';
import 'package:qr_flutter/qr_flutter.dart';
import 'package:get/get.dart';
import 'dart:developer' as developer;
import 'package:final_assignment_front/shared/utils/navigation_helper.dart';

class FineInformationPage extends StatefulWidget {
  const FineInformationPage({super.key});

  @override
  State<FineInformationPage> createState() => _FineInformationPageState();
}

class _FineInformationPageState extends State<FineInformationPage> {
  late FineInformationControllerApi fineApi;
  Future<List<FineInformation>> _finesFuture =
      Future<List<FineInformation>>.value(const <FineInformation>[]);
  final UserDashboardController controller =
      Get.find<UserDashboardController>();
  bool _isLoading = true;
  String _errorMessage = '';
  String? _currentDriverName;
  final Map<String, Widget> _qrCodes = {};
  StreamSubscription<PaymentStatusChange>? _paymentStatusSubscription;

  String? _paymentStatusOf(FineInformation fine) =>
      fine.paymentStatus ?? fine.status;

  String _paymentStatusLabel(String? status) {
    return PaymentStatus.fromCode(status)?.label ?? status ?? '未知';
  }

  bool _isPaid(String? status) =>
      PaymentStatus.fromCode(status) == PaymentStatus.paid;

  /// 由罚款支付状态派生的语义强调色，与 [PaymentStatusChip] 的色调保持一致。
  Color _paymentAccent(ThemeData theme, String? status) {
    final colors = theme.extension<AppColors>() ?? AppColors.light;
    switch (PaymentStatus.fromCode(status)) {
      case PaymentStatus.paid:
        return colors.success;
      case PaymentStatus.overdue:
        return colors.danger;
      case PaymentStatus.unpaid:
        return colors.warning;
      case PaymentStatus.partial:
        return colors.info;
      case PaymentStatus.waived:
      case PaymentStatus.unknown:
      default:
        return theme.colorScheme.onSurfaceVariant;
    }
  }

  @override
  void initState() {
    super.initState();
    fineApi = FineInformationControllerApi();
    _startBusinessEventSubscription();
    _initializeFines();
  }

  @override
  void dispose() {
    _paymentStatusSubscription?.cancel();
    super.dispose();
  }

  Future<void> _startBusinessEventSubscription() async {
    if (!Get.isRegistered<BusinessEventListener>()) {
      return;
    }
    final listener = Get.find<BusinessEventListener>();
    try {
      await listener.startListening();
      if (!mounted) return;
      _paymentStatusSubscription ??= listener.paymentStatusChanges.stream
          .listen(_handlePaymentStatusChange);
    } catch (e) {
      AppLogger.debug('Failed to start payment status listener: $e');
    }
  }

  Future<void> _handlePaymentStatusChange(PaymentStatusChange change) async {
    if (!mounted || change.fineId == null || change.newStatus.isEmpty) {
      return;
    }
    try {
      await _initializeFines();
      if (!mounted) return;
      if (change.settlementStatus != null) {
        _showSnackBar('罚款状态已更新为 ${_paymentStatusLabel(change.settlementStatus)}');
      }
    } catch (e) {
      AppLogger.debug('Payment status local update failed: $e');
    }
  }

  Future<void> _initializeFines() async {
    if (!mounted) return;
    setState(() {
      _isLoading = true;
      _errorMessage = '';
      _qrCodes.clear();
    });
    try {
      final snapshot=await FineRecordsController(Get.find<UserProfileService>(),fineApi).load();
      if(!mounted) return;
      _currentDriverName=snapshot.driverName;
      _finesFuture=Future.value(snapshot.records);
      final fines=snapshot.records;
      for (var fine in fines) {
        if (canPay(_paymentStatusOf(fine))) await _generateQRCode(fine);
      }
    } catch (e) {
      developer.log('Initialization error: $e');
      if (!mounted) return;
      setState(() {
        _isLoading = false;
        _errorMessage = '初始化失败: $e';
      });
    } finally {
      if (mounted) setState(() => _isLoading = false);
    }
  }

  Future<void> _generateQRCode(FineInformation fine) async {
    if (!mounted) return;
    try {
      final paymentCode = buildFinePaymentCode(fine);

      final qrWidget = QrImageView(
        data: paymentCode,
        version: QrVersions.auto,
        size: 200.0,
        backgroundColor: const Color(0xFFFFFFFF),
        eyeStyle: const QrEyeStyle(color: Color(0xFF7CB342)),
        dataModuleStyle: const QrDataModuleStyle(color: Color(0xFF7CB342)),
        // 绿色，与支付宝主题相近
        // embeddedImage: const AssetImage('assets/images/ic_logo.jpg'),
        // 支付宝 logo
        embeddedImageStyle: const QrEmbeddedImageStyle(size: Size(60, 60)),
      );
      final qrKey = fine.receiptNumber ?? fine.fineTime ?? 'unknown';
      setState(() {
        _qrCodes[qrKey] = qrWidget;
      });
      developer.log('Generated QR code for fine ${fine.receiptNumber}');
    } catch (e) {
      AppLogger.debug(
          'Failed to generate QR code for fine ${fine.receiptNumber}: $e');
      _showSnackBar('生成付款码失败: $e', isError: true);
    }
  }

  void _showSnackBar(String message, {bool isError = false}) {
    if (!mounted) return;
    showUserBusinessToast(context, message: message, isError: isError);
  }

  Future<void> _refreshFines() async {
    await _initializeFines();
  }

  void _showFineDetailsDialog(FineInformation fine) {
    final themeData = controller.currentBodyTheme.value;
    final qrKey = fine.receiptNumber ?? fine.fineTime ?? 'unknown';
    final hasQRCode =
        _qrCodes.containsKey(qrKey) && canPay(_paymentStatusOf(fine));

    showDialog(
      context: context,
      builder: (ctx) => AlertDialog(
        backgroundColor: themeData.colorScheme.surfaceContainer,
        title: Text(
          '罚款详情',
          style: themeData.textTheme.titleLarge?.copyWith(
            color: themeData.colorScheme.onSurface,
          ),
        ),
        content: SingleChildScrollView(
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.start,
            children: [
              _buildDetailRow(
                  '罚款金额',
                  '¥${fine.fineAmount?.toStringAsFixed(2) ?? "0.00"}',
                  themeData),
              _buildDetailRow('已缴金额',
                  fine.paidAmount == null ? '未提供' : '¥${fine.paidAmount!.toStringAsFixed(2)}', themeData),
              _buildDetailRow('待缴金额',
                  fine.unpaidAmount == null ? '未提供' : '¥${fine.unpaidAmount!.toStringAsFixed(2)}', themeData),
              _buildDetailRow('缴款人', fine.payee ?? '未知', themeData),
              _buildDetailRow('银行账号', fine.accountNumber ?? '未知', themeData),
              _buildDetailRow('银行名称', fine.bank ?? '未知', themeData),
              _buildDetailRow('收据编号', fine.receiptNumber ?? '未知', themeData),
              _buildDetailRow('罚款时间', fine.fineTime ?? '未知', themeData),
              _buildStatusRow(
                  '状态',
                  PaymentStatusChip(
                    status: PaymentStatus.fromCode(_paymentStatusOf(fine)) ??
                        PaymentStatus.unknown,
                  ),
                  themeData),
              _buildDetailRow('备注', fine.remarks ?? '无', themeData),
              if (hasQRCode) ...[
                const SizedBox(height: 16),
                Center(
                  child: Text(
                    '缴费信息二维码',
                    style: themeData.textTheme.bodyMedium?.copyWith(
                      color: themeData.colorScheme.onSurface,
                      fontWeight: FontWeight.w800,
                    ),
                  ),
                ),
                const SizedBox(height: 8),
                Center(
                  child: SizedBox(
                    width: 200,
                    height: 200,
                    child: _qrCodes[qrKey] ?? const CircularProgressIndicator(),
                  ),
                ),
              ],
            ],
          ),
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(ctx),
            child: Text(
              '关闭',
              style: themeData.textTheme.labelMedium?.copyWith(
                color: themeData.colorScheme.onSurface,
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildDetailRow(String label, String value, ThemeData themeData) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 4.0),
      child: Row(
        children: [
          Text(
            '$label: ',
            style: themeData.textTheme.bodyLarge?.copyWith(
              fontWeight: FontWeight.w800,
              color: themeData.colorScheme.onSurface,
            ),
          ),
          Expanded(
            child: Text(
              value,
              style: themeData.textTheme.bodyMedium?.copyWith(
                color: themeData.colorScheme.onSurfaceVariant,
              ),
            ),
          ),
        ],
      ),
    );
  }

  Widget _buildStatusRow(String label, Widget child, ThemeData themeData) {
    return Padding(
      padding: const EdgeInsets.symmetric(vertical: 4.0),
      child: Row(
        children: [
          Text(
            '$label: ',
            style: themeData.textTheme.bodyLarge?.copyWith(
              fontWeight: FontWeight.w800,
              color: themeData.colorScheme.onSurface,
            ),
          ),
          child,
        ],
      ),
    );
  }

  @override
  Widget build(BuildContext context) {
    final themeData = controller.currentBodyTheme.value;

    return DashboardPageTemplate(
      theme: themeData,
      title: '罚款缴纳',
      pageType: DashboardPageType.user,
      bodyIsScrollable: true,
      padding: EdgeInsets.zero,
      actions: [
        DashboardPageBarAction(
          icon: Icons.qr_code_rounded,
          tooltip: '出示缴费码',
          onPressed: () {
            if (Get.isRegistered<UserDashboardController>()) {
              Get.find<UserDashboardController>().navigateToPage(Routes.mainScan);
            }
          },
        ),
        DashboardPageBarAction(
          icon: Icons.menu_book_outlined,
          tooltip: '缴费说明',
          onPressed: () => GuideController.open('payment'),
        ),
      ],
      body: Column(
        children: [
          Padding(
            padding: const EdgeInsets.fromLTRB(16, 16, 16, 4),
            child: UserBusinessPageHeader(
              title: '罚款缴纳',
              subtitle: '核对个人罚款记录、缴款状态和线上付款码。',
              icon: Icons.credit_card_rounded,
              badge: _currentDriverName ?? '驾驶员',
              accentColor: const Color(0xFF25A7A0),
            ),
          ),
          Expanded(
            child: FutureBuilder<List<FineInformation>>(
              future: _finesFuture,
              builder: (context, snapshot) {
                developer.log(
                    'FutureBuilder state: ${snapshot.connectionState}, data: ${snapshot.data}, error: ${snapshot.error}');
                if (_errorMessage.isNotEmpty) {
                  return Center(
                    child: UserBusinessStatusPanel(
                      message: _errorMessage,
                      kind: UserBusinessStatusKind.error,
                      actionLabel: userBusinessMessageNeedsLogin(_errorMessage)
                          ? '重新登录'
                          : null,
                      onAction: userBusinessMessageNeedsLogin(_errorMessage)
                          ? () => NavigationHelper.offAllNamed(Routes.login)
                          : null,
                    ),
                  );
                }
                if (_isLoading ||
                    snapshot.connectionState == ConnectionState.waiting) {
                  return Center(
                    child: CircularProgressIndicator(
                      valueColor: AlwaysStoppedAnimation<Color>(
                          themeData.colorScheme.primary),
                    ),
                  );
                } else if (snapshot.hasError) {
                  return Center(
                    child: UserBusinessStatusPanel(
                      message: '加载罚款信息失败: ${snapshot.error}',
                      kind: UserBusinessStatusKind.error,
                    ),
                  );
                } else if (!snapshot.hasData || snapshot.data!.isEmpty) {
                  return Center(
                    child: UserBusinessStatusPanel(
                      message: _currentDriverName != null
                          ? '暂无与驾驶员 $_currentDriverName 匹配的罚款记录'
                          : '未找到驾驶员信息，请重新登录',
                      kind: _currentDriverName != null
                          ? UserBusinessStatusKind.empty
                          : UserBusinessStatusKind.error,
                      actionLabel: _currentDriverName == null ? '重新登录' : null,
                      onAction: _currentDriverName == null
                          ? () => NavigationHelper.offAllNamed(Routes.login)
                          : null,
                    ),
                  );
                } else {
                  final fines = snapshot.data!;
                  return RefreshIndicator(
                    onRefresh: _refreshFines,
                    child: ListView.builder(
                      padding: const EdgeInsets.fromLTRB(16, 8, 16, 16),
                      itemCount: fines.length,
                      itemBuilder: (context, index) {
                        final record = fines[index];
                        final amount = record.fineAmount ?? 0.0;
                        final payee = record.payee ?? '未知';
                        final date = record.fineTime ?? '未知';
                        final status = _paymentStatusOf(record);
                        final statusLabel = _paymentStatusLabel(status);
                        return UserBusinessRecordCard(
                          icon: _isPaid(status)
                              ? Icons.check_circle_outline_rounded
                              : Icons.payment_rounded,
                          title: '罚款金额：¥${amount.toStringAsFixed(2)}',
                          badge: statusLabel,
                          accentColor: _paymentAccent(themeData, status),
                          details: [
                            '缴款人：$payee',
                            '罚款时间：$date',
                            '票据编号：${record.receiptNumber ?? '未生成'}',
                          ],
                          onTap: () {
                            _showFineDetailsDialog(record);
                          },
                        );
                      },
                    ),
                  );
                }
              },
            ),
          ),
        ],
      ),
    );
  }
}
