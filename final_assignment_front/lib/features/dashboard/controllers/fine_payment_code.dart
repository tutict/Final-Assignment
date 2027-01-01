import 'dart:convert';
import 'package:final_assignment_front/features/model/fine_information.dart';

/// Encodes payment information using the backend's remaining balance.
String buildFinePaymentCode(FineInformation fine) {
  if (fine.fineId == null || fine.fineId! <= 0) {
    throw StateError('罚款资料不完整，请刷新后重试');
  }
  final amount = fine.unpaidAmount;
  if (amount == null || !amount.isFinite || amount <= 0) {
    throw StateError('没有有效的待缴金额，请刷新罚款数据');
  }
  return jsonEncode({
    'fineId': fine.fineId,
    'amount': amount.toStringAsFixed(2),
    'currency': 'CNY',
    'receiptNumber': fine.receiptNumber ?? fine.fineNumber,
    'payee': fine.payee ?? fine.driverName,
  });
}
