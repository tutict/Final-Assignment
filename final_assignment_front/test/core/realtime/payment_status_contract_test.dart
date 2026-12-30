import 'package:final_assignment_front/core/realtime/business_event_listener.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('attempt status and fine settlement remain independent', () {
    final event = PaymentStatusChange.fromJson({
      'paymentId': 1,
      'fineId': 2,
      'newStatus': 'Refunded',
      'settlementStatus': 'Partial',
    });
    expect(event.newStatus, 'Refunded');
    expect(event.settlementStatus, 'Partial');
    final legacy = PaymentStatusChange.fromJson({'paymentId': 1, 'newStatus': 'Success'});
    expect(legacy.settlementStatus, isNull);
  });
}
