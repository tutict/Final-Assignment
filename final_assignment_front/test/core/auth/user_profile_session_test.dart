import 'dart:async';
import 'package:final_assignment_front/core/auth/current_profile_gateway.dart';
import 'package:final_assignment_front/core/auth/user_profile_service.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:shared_preferences/shared_preferences.dart';

class ProfileGateway implements CurrentProfileGateway {
  ProfileGateway(this.response);
  final Future<Map<String, dynamic>?> response;
  int calls = 0;
  @override Future<Map<String, dynamic>?> getCurrentProfile() { calls++; return response; }
}
Map<String, dynamic> profile(int id, String username, {String? displayName}) => {
  'authUserId':id, 'username':username, 'displayName':displayName, 'roles':['USER'],
};
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  setUp(() => SharedPreferences.setMockInitialValues({}));
  test('an old profile request cannot replace a newly accepted account', () async {
    final delayed = Completer<Map<String, dynamic>?>();
    final gateway = ProfileGateway(delayed.future);
    final service = UserProfileService(gateway:gateway);
    final pending = service.getProfile();
    await Future<void>.delayed(Duration.zero);
    await service.persistFromLoginResponse(profile(2,'second-user'));
    delayed.complete(profile(1,'first-user'));
    expect((await pending).username,'second-user');
    expect((await service.getProfile()).username,'second-user');
    expect((await SharedPreferences.getInstance()).getString('username'),'second-user');
  });
  test('profile invalidation fetches fresh data instead of restoring old storage', () async {
    final gateway = ProfileGateway(Future.value(profile(1,'first-user',displayName:'fresh profile')));
    final service = UserProfileService(gateway:gateway);
    await service.persistFromLoginResponse(profile(1,'first-user',displayName:'old profile'));
    service.invalidate();
    expect((await service.getProfile()).displayName,'fresh profile');
    expect(gateway.calls,1);
  });
}
