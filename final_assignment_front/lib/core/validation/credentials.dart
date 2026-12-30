import 'dart:convert';
/// Minimum password length shared by login, registration, and reset flows.
/// Keep in sync with the backend password policy.
const int kMinPasswordLength = 8;

const String _kEmailEmptyMessage = '用户邮箱不能为空';
const String _kEmailInvalidMessage = '请输入有效的邮箱地址';
const String _kPasswordEmptyMessage = '密码不能为空';
final String kPasswordTooShortMessage = '密码至少 $kMinPasswordLength 位';

/// Validates an email address used as the login identifier.
/// Returns `null` when valid, otherwise a localized error message.
String? validateEmail(String? value) {
  if (value == null || value.trim().isEmpty) return _kEmailEmptyMessage;
  final emailRegex =
      RegExp(r'^[a-zA-Z0-9._%+-]+@[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}$');
  if (!emailRegex.hasMatch(value.trim())) return _kEmailInvalidMessage;
  return null;
}

/// Login accepts the account username or an email address.
String? validateLoginIdentifier(String? value) {
  if (value == null || value.trim().isEmpty) return '账号不能为空';
  return null;
}

String? validateLoginPassword(String? value) => value==null||value.isEmpty ? _kPasswordEmptyMessage : null;

/// Validates a password against the shared minimum-length policy.
/// Returns `null` when valid, otherwise a localized error message.
String? validatePassword(String? value) {
  if (value == null || value.trim().isEmpty) return _kPasswordEmptyMessage;
  if (value.length < kMinPasswordLength) return kPasswordTooShortMessage;
  if(value.length>100) return '密码最多100个字符';
  if(utf8.encode(value).length>72) return '密码UTF-8编码不能超过72字节';
  return null;
}
