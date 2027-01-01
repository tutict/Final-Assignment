import 'dart:convert';
import 'package:final_assignment_front/features/dashboard/controllers/fine_payment_code.dart';
import 'package:final_assignment_front/features/model/fine_information.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('部分退款后的信息码使用后台待缴30而非罚款100', () {
    final fine = FineInformation.fromJson({'fineId':91,'fineAmount':100,'totalAmount':100,
      'paidAmount':70,'unpaidAmount':30,'paymentStatus':'Partial'});
    final code = jsonDecode(buildFinePaymentCode(fine)) as Map<String,dynamic>;
    expect(code['fineId'],91);
    expect(code['amount'],'30.00');
    expect(code['currency'],'CNY');
  });
  test('缺少待缴金额时不猜测全额罚款', () {
    expect(() => buildFinePaymentCode(const FineInformation(fineId:91,fineAmount:100)),throwsStateError);
  });
  test('已结清罚款不生成待缴信息码', () {
    expect(() => buildFinePaymentCode(const FineInformation(fineId:91,unpaidAmount:0)),throwsStateError);
  });
}
