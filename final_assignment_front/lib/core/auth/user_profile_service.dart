import 'dart:convert';

import 'package:final_assignment_front/core/auth/role_utils.dart';
import 'package:final_assignment_front/core/auth/user_profile.dart';
import 'package:final_assignment_front/core/utils/app_logger.dart';
import 'current_profile_gateway.dart';
import 'package:get/get.dart';
import 'package:shared_preferences/shared_preferences.dart';

class UserProfileService extends GetxService {
  UserProfileService({this.gateway});

  static const _profileCacheVersion = '3';

  final CurrentProfileGateway? gateway;
  UserProfile? _cachedProfile;
  final profile = Rxn<UserProfile>();
  // Changes only at login/logout, not when ordinary profile metadata is refreshed.
  final sessionRevision = 0.obs;
  int _revision = 0;
  bool _allowStoredProfile = true;
  bool _sessionCleared = false;
  Future<void> _storageWrite = Future<void>.value();

  Future<UserProfile> getProfile() async {
    if (_cachedProfile != null) return _cachedProfile!;
    if (_sessionCleared) throw StateError('No active profile session');
    final revision = _revision;

    final storedProfile = _allowStoredProfile
        ? await _loadFromStorage(requireFreshCache: true)
        : null;
    if (revision != _revision) return getProfile();
    if (storedProfile != null) {
      _cachedProfile = storedProfile;
      profile.value = storedProfile;
      return storedProfile;
    }

    return _fetchFromServer(revision);
  }

  Future<String?> get driverId async =>
      (await getProfile()).driverId?.toString();

  Future<String> get authUserId async =>
      (await getProfile()).authUserId.toString();

  void invalidate() {
    _revision++;
    _allowStoredProfile = false;
    _cachedProfile = null;
  }

  void clearSession() {
    invalidate();
    _sessionCleared = true;
    sessionRevision.value++;
    profile.value = null;
  }

  Future<void> clearStoredProfile() => _serializeStorage(() async {
    final prefs = await SharedPreferences.getInstance();
    for (final key in _profileKeys) {
      await prefs.remove(key);
    }
  });

  Future<void> _serializeStorage(Future<void> Function() write) {
    final next = _storageWrite.then((_) => write());
    // Each caller receives its failure; a failed write must not block a later session.
    _storageWrite = next.then<void>((_) {}, onError: (Object _, StackTrace _) {});
    return next;
  }

  static const _profileKeys = [
    'user_profile_cache_version', 'auth_user_id', 'authUserId', 'userId',
    'username', 'userName', 'roles', 'userRole', 'displayName', 'email',
    'userEmail', 'phoneNumber', 'driver_id', 'driverId', 'driverName',
    'driverLicenseNumber', 'idCardNumber',
  ];

  Future<void> persistFromLoginResponse(Map<String, dynamic> result) async {
    final revision = ++_revision;
    _allowStoredProfile = false;
    _sessionCleared = false;
    sessionRevision.value++;
    final data = _unwrapPayload(result);

    final userData = data['user'];
    final authUserId = data['authUserId'] ??
        data['userId'] ??
        (userData is Map ? userData['authUserId'] ?? userData['userId'] : null);
    if (authUserId == null) {
      _cachedProfile = null;
      profile.value = null;
      await clearStoredProfile();
      return;
    }

    final acceptedProfile = _normalizeProfile(UserProfile.fromJson({
      'authUserId': authUserId,
      'username':
          data['username'] ?? (userData is Map ? userData['username'] : null),
      'displayName': data['displayName'],
      'email': data['email'],
      'phoneNumber': data['phoneNumber'],
      'roles': data['roleCodes'] ?? data['roles'],
      'driverId':
          data['driverId'] ?? (userData is Map ? userData['driverId'] : null),
      'driverName': data['driverName'],
    }));

    _cachedProfile = acceptedProfile;
    profile.value = acceptedProfile;
    await _persist(acceptedProfile, revision);
  }

  Future<UserProfile> _fetchFromServer(int revision) async {
    Map<String, dynamic>? data;
    try {
      data = await (gateway ?? Get.find<CurrentProfileGateway>()).getCurrentProfile();
    } catch (_) {
      if (revision != _revision) return getProfile();
      rethrow;
    }
    if (revision != _revision) return getProfile();

    if (data == null) {
      AppLogger.error('Profile endpoint not found - may be using Cloud auth');
      throw StateError('Profile endpoint not found');
    }

    final fetchedProfile = _normalizeProfile(UserProfile.fromJson(data));
    _cachedProfile = fetchedProfile;
    profile.value = fetchedProfile;
    await _persist(fetchedProfile, revision);
    return revision == _revision ? fetchedProfile : getProfile();
  }

  Future<UserProfile?> _loadFromStorage(
      {required bool requireFreshCache}) async {
    final prefs = await SharedPreferences.getInstance();
    if (requireFreshCache &&
        prefs.getString('user_profile_cache_version') != _profileCacheVersion) {
      return null;
    }

    final values = {
      'auth_user_id': prefs.getString('auth_user_id'),
      'authUserId': prefs.getString('authUserId'),
      'userId': prefs.getString('userId'),
      'username': prefs.getString('username'),
      'userName': prefs.getString('userName'),
      'displayName': prefs.getString('displayName'),
      'email': prefs.getString('email'),
      'userEmail': prefs.getString('userEmail'),
      'phoneNumber': prefs.getString('phoneNumber'),
      'roles': prefs.getString('roles'),
      'userRole': prefs.getString('userRole'),
      'driver_id': prefs.getString('driver_id'),
      'driverId': prefs.getString('driverId'),
      'driverName': prefs.getString('driverName'),
    };

    if ((values['auth_user_id'] ?? values['authUserId'] ?? values['userId']) ==
        null) {
      return null;
    }

    try {
      final profile = UserProfile.fromStorage(values);
      if (_looksCorruptedText(profile.displayName) ||
          _looksCorruptedText(profile.driverName)) {
        return null;
      }
      return profile;
    } catch (error, stackTrace) {
      AppLogger.error(
        'Failed to load user profile from storage',
        error: error,
        stackTrace: stackTrace,
      );
      return null;
    }
  }

  bool _looksCorruptedText(String? value) {
    final compact = value?.replaceAll(RegExp(r'\s+'), '') ?? '';
    if (compact.isEmpty) return false;
    if (compact.contains('\uFFFD')) return true;

    final questionMarks = '?'.allMatches(compact).length;
    if (questionMarks >= 3 && questionMarks / compact.length > 0.45) {
      return true;
    }

    const mojibakeMarkers = ['Ã', 'Â', 'ä', 'å', 'æ', 'ç', 'è', 'é'];
    final markerCount =
        mojibakeMarkers.where((marker) => compact.contains(marker)).length;
    return markerCount >= 2 && !compact.contains('@');
  }

  UserProfile _normalizeProfile(UserProfile profile) {
    final displayName = _looksCorruptedText(profile.displayName)
        ? profile.username
        : profile.displayName;
    final driverName = _looksCorruptedText(profile.driverName)
        ? displayName ?? profile.username
        : profile.driverName;

    if (displayName == profile.displayName &&
        driverName == profile.driverName) {
      return profile;
    }

    return UserProfile(
      authUserId: profile.authUserId,
      username: profile.username,
      displayName: displayName,
      email: profile.email,
      phoneNumber: profile.phoneNumber,
      roles: profile.roles,
      driverId: profile.driverId,
      driverName: driverName,
    );
  }

  Future<void> _persist(UserProfile profile, int revision) => _serializeStorage(() async {
    if (revision != _revision) return;
    final prefs = await SharedPreferences.getInstance();
    if (revision != _revision) return;
    final authUserId = profile.authUserId.toString();
    await prefs.remove('user_profile_cache_version');
    await prefs.remove('driverLicenseNumber');
    await prefs.remove('idCardNumber');
    await prefs.setString('auth_user_id', authUserId);
    await prefs.setString('authUserId', authUserId);
    await prefs.setString('userId', authUserId);
    await prefs.setString('username', profile.username);
    await prefs.setString('userName', profile.username);
    await prefs.setString('roles', jsonEncode(profile.roles));

    await prefs.setString('userRole', RoleUtils.preferredRole(profile.roles));
    if (profile.displayName != null) {
      await prefs.setString('displayName', profile.displayName!);
    } else {
      await prefs.remove('displayName');
    }
    if (profile.email != null) {
      await prefs.setString('email', profile.email!);
      await prefs.setString('userEmail', profile.email!);
    } else {
      await prefs.remove('email');
      await prefs.remove('userEmail');
    }
    if (profile.phoneNumber != null) {
      await prefs.setString('phoneNumber', profile.phoneNumber!);
    } else {
      await prefs.remove('phoneNumber');
    }
    if (profile.driverId != null) {
      final driverId = profile.driverId.toString();
      await prefs.setString('driver_id', driverId);
      await prefs.setString('driverId', driverId);
    } else {
      await prefs.remove('driver_id');
      await prefs.remove('driverId');
    }
    if (profile.driverName != null) {
      await prefs.setString('driverName', profile.driverName!);
    } else {
      await prefs.remove('driverName');
    }
    await prefs.setString('user_profile_cache_version', _profileCacheVersion);
  });

  Map<String, dynamic> _unwrapPayload(Map<String, dynamic> body) {
    final payload = body['success'] == true && body['data'] is Map
        ? body['data'] as Map
        : body;
    return Map<String, dynamic>.from(payload);
  }
}
