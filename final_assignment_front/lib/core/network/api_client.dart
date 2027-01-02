import 'package:final_assignment_front/core/utils/app_logger.dart';

import 'dart:async';
import 'dart:convert';

import 'package:flutter/foundation.dart';
import 'package:get/get.dart';
import 'package:http/http.dart' as http;
import 'package:uuid/uuid.dart';
import 'package:web_socket_channel/web_socket_channel.dart';

import '../../utils/services/auth_token_store.dart';
import '../../utils/services/authentication.dart';
import '../../utils/services/http_bearer_auth.dart';
import '../../utils/services/query_param.dart';
import '../auth/auth_service.dart';
import '../config/app_config.dart';
import 'app_exception.dart';
import 'client_factory.dart' as client_factory;
import 'interceptor.dart';
import 'realtime_connection_failure.dart';

export '../../utils/services/query_param.dart';

class ApiClient {
  static ApiClient get defaultClient =>
      Get.isRegistered<ApiClient>() ? Get.find<ApiClient>() : ApiClient();
  void Function()? onReconnected;
  ApiClient({String? basePath, http.Client? client})
    : basePath = basePath ?? AppConfig.apiBaseUrl,
      client = client ?? _createHttpClient();

  String basePath;
  http.Client client;

  final Map<String, String> _defaultHeaderMap = {};
  final Map<String, Authentication> _authentications = {
    'bearerAuth': HttpBearerAuth(),
  };

  static const _uuid = Uuid();
  final RegExp _regList = RegExp(r'^List<(.*)>$');
  final RegExp _regMap = RegExp(r'^Map<String,(.*)>$');

  WebSocketChannel? _wsChannel;
  StreamSubscription<dynamic>? _wsSubscription;
  String? _wsUrl;
  String? _lastWsPath;
  List<QueryParam> _lastWsQueryParams = const [];
  bool _manualWsClose = false;
  bool _isReconnecting = false;
  int _wsRevision = 0;
  Timer? _reconnectTimer;
  int _reconnectAttempts = 0;
  bool _reconnectFailureReported = false;
  bool _refreshOnReconnect = false;
  final _realtimeFailureController =
      StreamController<RealtimeConnectionFailure>.broadcast();
  final Map<String, Completer<Map<String, dynamic>>> _pendingRequests = {};
  final StreamController<String> _wsMessageController =
      StreamController<String>.broadcast();
  static const int _maxReconnectAttempts = 5;
  static const bool _logHttpBody = bool.fromEnvironment(
    'LOG_HTTP_BODY',
    defaultValue: false,
  );
  static const Set<String> _sensitiveHeaders = {
    'authorization',
    'cookie',
    'set-cookie',
    'proxy-authorization',
  };
  static const Duration _initialReconnectDelay = Duration(seconds: 1);

  Stream<String> get wsMessageStream => _wsMessageController.stream;
  Stream<RealtimeConnectionFailure> get realtimeFailures =>
      _realtimeFailureController.stream;
  bool get isWebSocketConnected =>
      !_manualWsClose && _wsChannel != null && _wsSubscription != null;

  static http.Client _createHttpClient() {
    final rawClient = client_factory.createHttpClient();
    if (Get.isRegistered<ApiRequestLoggingInterceptor>()) {
      return Get.find<ApiRequestLoggingInterceptor>().wrap(rawClient);
    }
    return rawClient;
  }

  void addDefaultHeader(String key, String value) {
    _defaultHeaderMap[key] = value;
  }

  void setJwtToken(String token) {
    final bearerAuth = _authentications['bearerAuth'] as HttpBearerAuth;
    bearerAuth.setAccessToken(token);
    if (kDebugMode) {
      AppLogger.debug('JWT Token set in ApiClient');
    }
  }

  String? get jwtToken {
    final bearerAuth = _authentications['bearerAuth'] as HttpBearerAuth;
    return bearerAuth.getAccessTokenString();
  }

  String? _stripQuotes(String? value) {
    if (value == null) return null;
    return value.replaceAll('"', '').trim();
  }

  dynamic _deserialize(dynamic value, String targetType) {
    try {
      switch (targetType) {
        case 'String':
          return value is String ? _stripQuotes(value) : '$value';
        case 'int':
          return value is int ? value : int.tryParse('$value');
        case 'bool':
          return value is bool ? value : '$value'.toLowerCase() == 'true';
        case 'double':
          return value is double ? value : double.tryParse('$value');
        case 'DateTime':
          return value != null ? DateTime.tryParse(value as String) : null;
        case 'Map<String, dynamic>':
          return value as Map<String, dynamic>;
        case 'List<dynamic>':
          return value as List<dynamic>;
        default:
          RegExpMatch? match;
          if (value is List &&
              (match = _regList.firstMatch(targetType)) != null) {
            final newTargetType = match!.group(1)!;
            return value.map((v) => _deserialize(v, newTargetType)).toList();
          } else if (value is Map &&
              (match = _regMap.firstMatch(targetType)) != null) {
            final newTargetType = match!.group(1)!;
            if (newTargetType == 'dynamic') {
              return value as Map<String, dynamic>;
            }
            return Map<String, dynamic>.fromIterables(
              value.keys.cast<String>(),
              value.values.map((v) => _deserialize(v, newTargetType)),
            );
          }
          return value;
      }
    } on Exception catch (error, stackTrace) {
      AppLogger.error('Deserialization error for $targetType: $error');
      throw AppException.withInner(
        500,
        'Exception during deserialization: $error',
        error,
        stackTrace,
      );
    }
  }

  dynamic deserialize(String jsonStr, String targetType) {
    targetType = targetType.replaceAll(' ', '');
    if (targetType == 'String') return jsonStr;
    return _deserialize(jsonDecode(jsonStr), targetType);
  }

  String serialize(Object obj) => jsonEncode(obj);

  Future<http.Response> invokeAPI(
    String path,
    String method,
    Iterable<QueryParam> queryParams,
    Object? body,
    Map<String, String> headerParams,
    Map<String, String> formParams,
    String? nullableContentType,
    List<String> authNames, {
    Set<int> passThroughStatusCodes = const {},
    bool isRetry = false,
  }) async {
    final auth =
        authNames.contains('bearerAuth') && Get.isRegistered<AuthService>()
        ? Get.find<AuthService>()
        : null;
    final revision = auth?.sessionRevision;
    bool sameSession() => auth == null || revision == auth.sessionRevision;
    void requireSameSession() {
      if (!sameSession()) {
        throw const AppException(
          type: AppErrorType.network,
          message: '账户已切换，请在当前账户重新操作',
        );
      }
    }

    try {
      final normalizedMethod = method.toUpperCase();
      if (normalizedMethod == 'WS_CONNECT') {
        await connectWebSocket(path, queryParams);
        return http.Response('', 200);
      }
      if (normalizedMethod == 'WS_SEND') {
        await sendWsMessage(body as Map<String, dynamic>);
        return http.Response('', 200);
      }
      if (normalizedMethod == 'WS_CLOSE') {
        closeWebSocket();
        return http.Response('', 200);
      }

      final queryParamsList = queryParams.toList();
      await _refreshJwtForAuth(authNames);
      await _loadJwtForAuth(authNames);
      requireSameSession();
      _updateParamsForAuth(authNames, queryParamsList, headerParams);

      headerParams.addAll(_defaultHeaderMap);
      final contentType =
          nullableContentType ?? 'application/json; charset=utf-8';
      headerParams['Content-Type'] = contentType;

      final uri = _buildUri(path, queryParamsList);
      if (kDebugMode) {
        AppLogger.debug('Request URL: $uri');
        AppLogger.debug(
          'Final Request Headers: ${_redactHeaders(headerParams)}',
        );
      }

      final msgBody =
          contentType.startsWith('application/x-www-form-urlencoded')
          ? formParams
          : contentType.startsWith('text/plain')
          ? (body as String? ?? '')
          : serialize(body ?? {});

      final response = await _sendHttp(
        normalizedMethod,
        uri,
        headerParams,
        msgBody,
      ).timeout(const Duration(seconds: 30));
      requireSameSession();

      if (kDebugMode && _logHttpBody) {
        AppLogger.debug('Response: ${response.statusCode} - ${response.body}');
      }

      if (response.statusCode == 208) {
        return http.Response(
          jsonEncode({'success': true, 'data': null}),
          response.statusCode,
          headers: response.headers,
          request: response.request,
          reasonPhrase: response.reasonPhrase,
        );
      }

      if (response.statusCode == 401 &&
          !isRetry &&
          authNames.contains('bearerAuth') &&
          !passThroughStatusCodes.contains(401)) {
        final refreshStatus = await _safeRefreshToken();
        requireSameSession();
        if (refreshStatus == SessionRefreshStatus.success) {
          return await invokeAPI(
            path,
            method,
            queryParams,
            body,
            Map<String, String>.from(headerParams),
            formParams,
            nullableContentType,
            authNames,
            passThroughStatusCodes: passThroughStatusCodes,
            isRetry: true,
          );
        }
        if (refreshStatus == SessionRefreshStatus.rejected) {
          throw const AppException(
            type: AppErrorType.unauthorized,
            message: 'Login expired',
            statusCode: 401,
          );
        }
        // 瞬时失败：保留 refresh token 与会话，交给用户稍后重试。
        throw const AppException(
          type: AppErrorType.network,
          message: '登录状态续期失败，请检查网络后重试',
        );
      }

      _throwIfErrorResponse(
        response,
        passThroughStatusCodes: passThroughStatusCodes,
      );
      return response;
    } on AppException catch (e) {
      if (sameSession()) {
        await _handleAppException(e, expectedRevision: revision);
      }
      rethrow;
    } on TimeoutException catch (e) {
      final exception = AppException.fromError(e);
      if (sameSession()) {
        await _handleAppException(exception, expectedRevision: revision);
      }
      throw exception;
    } on http.ClientException catch (e) {
      final exception = AppException.fromError(e);
      if (sameSession()) {
        await _handleAppException(exception, expectedRevision: revision);
      }
      throw exception;
    } catch (e) {
      final exception = AppException.fromError(e);
      if (sameSession()) {
        await _handleAppException(exception, expectedRevision: revision);
      }
      throw exception;
    }
  }

  void _throwIfErrorResponse(
    http.Response response, {
    Set<int> passThroughStatusCodes = const {},
  }) {
    if (passThroughStatusCodes.contains(response.statusCode)) return;
    if (!AppException.isErrorStatus(response.statusCode)) return;
    throw AppException.fromResponse(response);
  }

  Future<void> _handleAppException(
    AppException exception, {
    int? expectedRevision,
  }) async {
    if (!Get.isRegistered<AuthService>()) return;
    final authService = Get.find<AuthService>();
    if (exception.type == AppErrorType.unauthorized) {
      await authService.handleUnauthorized(expectedRevision: expectedRevision);
      return;
    }
    if (exception.type == AppErrorType.forbidden) {
      await authService.handleForbidden(message: exception.message);
    }
  }

  Future<SessionRefreshStatus> _safeRefreshToken() async {
    if (!Get.isRegistered<AuthService>()) return SessionRefreshStatus.rejected;
    try {
      final status = await Get.find<AuthService>().refreshSession();
      if (status == SessionRefreshStatus.success) {
        final token = await AuthTokenStore.instance.getJwtToken();
        if (token != null && token.isNotEmpty) setJwtToken(token);
      }
      return status;
    } catch (_) {
      return SessionRefreshStatus.transientFailure;
    }
  }

  Future<void> _refreshJwtForAuth(List<String> authNames) async {
    if (!authNames.contains('bearerAuth')) return;
    if (!Get.isRegistered<AuthService>()) return;
    // 不在续期内部直接跳登录：瞬时失败时保留会话，由调用方提示重试；
    // 只有确认不可恢复（refresh token 已不存在/被拒）才抛 unauthorized。
    await Get.find<AuthService>().requireValidSession();
  }

  Future<void> _loadJwtForAuth(List<String> authNames) async {
    if (!authNames.contains('bearerAuth')) return;

    final token = await AuthTokenStore.instance.getJwtToken();
    if (token != null && token.isNotEmpty) {
      setJwtToken(token);
    }
  }

  Map<String, String> _redactHeaders(Map<String, String> headers) {
    return {
      for (final entry in headers.entries)
        entry.key: _sensitiveHeaders.contains(entry.key.toLowerCase())
            ? '<redacted>'
            : entry.value,
    };
  }

  Uri _buildUri(String path, Iterable<QueryParam> queryParams) {
    final rawUri = Uri.parse(_joinBasePath(path));
    final mergedQuery = <String, String>{
      ...rawUri.queryParameters,
      for (final p in queryParams)
        if (p.value.isNotEmpty) p.name: p.value,
    };
    return rawUri.replace(
      queryParameters: mergedQuery.isEmpty ? null : mergedQuery,
    );
  }

  String _joinBasePath(String path) {
    if (path.startsWith('http://') || path.startsWith('https://')) {
      return path;
    }
    final normalizedBase = basePath.endsWith('/')
        ? basePath.substring(0, basePath.length - 1)
        : basePath;
    final normalizedPath = path.startsWith('/') ? path : '/$path';
    return normalizedBase + normalizedPath;
  }

  Future<http.Response> _sendHttp(
    String method,
    Uri uri,
    Map<String, String> headers,
    Object body,
  ) {
    switch (method) {
      case 'POST':
        return client.post(uri, headers: headers, body: body);
      case 'PUT':
        return client.put(uri, headers: headers, body: body);
      case 'PATCH':
        return client.patch(uri, headers: headers, body: body);
      case 'DELETE':
        return client.delete(uri, headers: headers);
      case 'HEAD':
        return client.head(uri, headers: headers);
      case 'GET':
      default:
        return client.get(uri, headers: headers);
    }
  }

  void _updateParamsForAuth(
    List<String> authNames,
    List<QueryParam> queryParams,
    Map<String, String> headerParams,
  ) {
    for (final authName in authNames) {
      final auth = _authentications[authName];
      if (auth == null) {
        throw ArgumentError('Authentication undefined: $authName');
      }
      auth.applyToParams(queryParams, headerParams);
    }
  }

  T? getAuthentication<T extends Authentication>(String name) {
    final authentication = _authentications[name];
    return authentication is T ? authentication : null;
  }

  Future<void> connectWs(
    String path, {
    List<QueryParam> params = const [],
  }) async {
    await connectWebSocket(path, params);
  }

  Future<void> connectWebSocket(
    String path,
    Iterable<QueryParam> queryParams,
  ) async {
    closeWebSocket(manual: false);
    final revision = _wsRevision;
    _lastWsPath = path;
    _lastWsQueryParams = List<QueryParam>.unmodifiable(queryParams);
    _manualWsClose = false;

    if (Get.isRegistered<AuthService>()) {
      await Get.find<AuthService>().requireValidSession();
      if (revision != _wsRevision) {
        throw AppException.http(409, 'WebSocket session changed');
      }
    }

    final token = await AuthTokenStore.instance.getJwtToken();
    if (revision != _wsRevision) {
      throw AppException.http(409, 'WebSocket session changed');
    }
    if (token == null || token.isEmpty) {
      throw AppException.http(401, 'WebSocket session missing');
    }
    setJwtToken(token);

    final wsTicket = AppConfig.isWeb ? await _issueWsTicket(token) : null;
    if (revision != _wsRevision) {
      throw AppException.http(409, 'WebSocket session changed');
    }
    final wsUri = _buildWsUri(_normalizeWsPath(path), queryParams, wsTicket);
    final headers = <String, dynamic>{};
    if (!AppConfig.isWeb) {
      headers['Authorization'] = 'Bearer $token';
    }

    final channel = connectWebSocketFactory(
      wsUri,
      headers: headers.isEmpty ? null : headers,
    );
    _wsChannel = channel;
    _wsUrl = wsUri.toString();
    _wsSubscription = channel.stream.listen(
      (data) {
        if (revision == _wsRevision) _handleWsData(data);
      },
      onError: (Object error) {
        if (revision != _wsRevision) return;
        _completePendingWithError(
          AppException.http(500, 'WebSocket error: $error'),
        );
        _handleWsDisconnect(error);
      },
      onDone: () {
        if (revision != _wsRevision) return;
        _completePendingWithError(AppException.http(500, 'WebSocket closed'));
        _handleWsDisconnect(null);
      },
    );
    await channel.ready;
    if (revision != _wsRevision) {
      throw AppException.http(409, 'WebSocket session changed');
    }
    _reconnectAttempts = 0;
    _reconnectFailureReported = false;
    _isReconnecting = false;

    if (kDebugMode) {
      AppLogger.debug('[WebSocket connected] ${_sanitizeWsUrl(_wsUrl ?? '')}');
    }
  }

  Future<String> _issueWsTicket(String token) async {
    final response = await client
        .post(
          Uri.parse('${AppConfig.apiBaseUrl}/api/ws-ticket'),
          headers: {'Authorization': 'Bearer $token'},
        )
        .timeout(const Duration(seconds: 10));
    if (response.statusCode != 200 || response.body.isEmpty) {
      throw AppException.http(
        response.statusCode,
        'Failed to issue WebSocket ticket',
      );
    }

    final decoded = jsonDecode(response.body);
    final payload = decoded is Map<String, dynamic> && decoded['data'] is Map
        ? Map<String, dynamic>.from(decoded['data'] as Map)
        : decoded as Map<String, dynamic>;
    final ticket = payload['ticket']?.toString();
    if (ticket == null || ticket.isEmpty) {
      throw AppException.http(500, 'WebSocket ticket response is invalid');
    }
    return ticket;
  }

  Uri _buildWsUri(
    String path,
    Iterable<QueryParam> queryParams,
    String? token,
  ) {
    final base = Uri.parse(AppConfig.wsBaseUrl);
    final wsPath = _joinWsPath(base.path, path);
    final mergedQuery = <String, String>{
      ...base.queryParameters,
      for (final p in queryParams)
        if (p.value.isNotEmpty) p.name: p.value,
      if (token != null && token.isNotEmpty) 'ws_ticket': token,
    };
    return base.replace(
      path: wsPath,
      queryParameters: mergedQuery.isEmpty ? null : mergedQuery,
    );
  }

  String _normalizeWsPath(String path) {
    final normalized = path.startsWith('/') ? path : '/$path';
    return normalized == '/eventbus' ? '/eventbus/websocket' : normalized;
  }

  String _joinWsPath(String basePath, String path) {
    final normalizedBase = basePath == '/' || basePath.isEmpty
        ? ''
        : (basePath.startsWith('/') ? basePath : '/$basePath').replaceFirst(
            RegExp(r'/+$'),
            '',
          );
    final normalizedPath = path.isEmpty
        ? ''
        : (path.startsWith('/') ? path : '/$path').replaceFirst(
            RegExp(r'/+$'),
            '',
          );

    if (normalizedPath.isEmpty) {
      return normalizedBase.isEmpty ? '/' : normalizedBase;
    }
    if (normalizedBase.isEmpty) {
      return normalizedPath;
    }
    if (normalizedPath == normalizedBase ||
        normalizedPath.startsWith('$normalizedBase/')) {
      return normalizedPath;
    }
    return '$normalizedBase$normalizedPath';
  }

  WebSocketChannel connectWebSocketFactory(
    Uri uri, {
    Map<String, dynamic>? headers,
  }) {
    return client_factory.connectWebSocket(uri, headers: headers);
  }

  Future<Map<String, dynamic>> sendWs(Map<String, dynamic> message) {
    return sendWsMessage(message);
  }

  Future<Map<String, dynamic>> sendWsMessage(
    Map<String, dynamic> message,
  ) async {
    final channel = _wsChannel;
    if (channel == null || _wsSubscription == null) {
      throw AppException.http(500, 'WebSocket not connected');
    }

    final requestId = message['requestId']?.toString() ?? _uuid.v4();
    final outbound = Map<String, dynamic>.from(message)
      ..['requestId'] = requestId;
    final completer = Completer<Map<String, dynamic>>();
    _pendingRequests[requestId] = completer;

    try {
      channel.sink.add(jsonEncode(outbound));
      final decoded = await completer.future.timeout(
        const Duration(seconds: 30),
      );
      if (decoded.containsKey('error')) {
        final errorMessage = decoded['error'].toString();
        if (errorMessage.contains('No such WsAction')) {
          AppLogger.error('WsAction not found: $errorMessage');
          throw const AppException(
            type: AppErrorType.businessError,
            message: '功能暂时不可用，请稍后重试',
            statusCode: 400,
          );
        }
        throw AppException.http(400, errorMessage);
      }
      return decoded;
    } on TimeoutException {
      _pendingRequests.remove(requestId);
      throw AppException.http(504, 'WebSocket request timed out');
    } on AppException {
      rethrow;
    } catch (error) {
      _pendingRequests.remove(requestId);
      throw AppException.http(500, 'WebSocket read error: $error');
    }
  }

  void _handleWsDisconnect(Object? error) {
    if (_manualWsClose) {
      return;
    }

    if (_isAuthError(error)) {
      _scheduleReconnect(refreshAuthentication: true);
      return;
    }

    _scheduleReconnect();
  }

  bool _isAuthError(Object? error) {
    final text = error?.toString().toLowerCase() ?? '';
    return text.contains('401') ||
        text.contains('unauthorized') ||
        text.contains('handshake') ||
        text.contains('authentication') ||
        text.contains('forbidden');
  }

  Future<void> _retryConnectAfterRefresh() async {
    final revision = _wsRevision;
    final auth = Get.isRegistered<AuthService>() ? Get.find<AuthService>() : null;
    final sessionRevision = auth?.sessionRevision;
    final status = await auth?.refreshSession() ?? SessionRefreshStatus.rejected;
    if (revision != _wsRevision || _manualWsClose ||
        auth?.sessionRevision != sessionRevision) {
      return;
    }
    if (status == SessionRefreshStatus.success) {
      final connecting = connectWebSocket(
          _lastWsPath ?? '/eventbus/websocket', _lastWsQueryParams);
      final connectingRevision = _wsRevision;
      try {
        await connecting;
        if (connectingRevision == _wsRevision && !_manualWsClose) {
          onReconnected?.call();
        }
      } catch (error) {
        if (connectingRevision == _wsRevision && !_manualWsClose) {
          _scheduleReconnect();
        }
      }
      return;
    }
    if (status == SessionRefreshStatus.transientFailure) {
      _scheduleReconnect();
      return;
    }
    closeWebSocket();
    _realtimeFailureController.add(RealtimeConnectionFailure(
      kind: RealtimeFailureKind.sessionRejected,
      error: const AppException(type: AppErrorType.unauthorized,
          message: '登录已失效，请重新登录', statusCode: 401),
      sessionRevision: sessionRevision,
    ));
  }

  void _scheduleReconnect({bool refreshAuthentication = false}) {
    if (_manualWsClose) return;
    _refreshOnReconnect = _refreshOnReconnect || refreshAuthentication;
    if (_isReconnecting || _reconnectAttempts >= _maxReconnectAttempts) {
      if (_reconnectAttempts >= _maxReconnectAttempts && !_reconnectFailureReported) {
        _reconnectFailureReported = true;
        AppLogger.error('WebSocket max reconnect attempts reached');
        _realtimeFailureController.add(RealtimeConnectionFailure(
          kind: RealtimeFailureKind.retryExhausted,
          error: const AppException(type: AppErrorType.network,
              message: '实时连接已断开，请刷新页面'),
          sessionRevision: Get.isRegistered<AuthService>()
              ? Get.find<AuthService>().sessionRevision : null,
        ));
      }
      return;
    }

    _isReconnecting = true;
    final exponent = 1 << (_reconnectAttempts.clamp(0, 4));
    final delay = Duration(
      milliseconds: _initialReconnectDelay.inMilliseconds * exponent,
    );

    final revision = _wsRevision;
    _reconnectTimer = Timer(delay, () async {
      if (revision != _wsRevision || _manualWsClose) return;
      _isReconnecting = false;
      _reconnectAttempts++;
      if (_refreshOnReconnect) {
        _refreshOnReconnect = false;
        await _retryConnectAfterRefresh();
        return;
      }
      final connecting = connectWebSocket(
        _lastWsPath ?? '/eventbus/websocket',
        _lastWsQueryParams,
      );
      final connectingRevision = _wsRevision;
      try {
        await connecting;
        if (connectingRevision != _wsRevision || _manualWsClose) return;
        _reconnectAttempts = 0;
        onReconnected?.call();
      } catch (error) {
        if (connectingRevision != _wsRevision || _manualWsClose) return;
        _scheduleReconnect();
      }
    });
  }

  void _handleWsData(dynamic data) {
    try {
      final rawMessage = data as String;
      final decoded = jsonDecode(rawMessage);
      if (decoded is! Map<String, dynamic>) {
        throw AppException.http(400, 'WebSocket response is not a JSON object');
      }

      final requestId = decoded['requestId']?.toString();
      Completer<Map<String, dynamic>>? completer;
      if (requestId != null) {
        completer = _pendingRequests.remove(requestId);
      } else if (!_isBusinessPushMessage(decoded) &&
          _pendingRequests.length == 1) {
        final fallbackId = _pendingRequests.keys.single;
        completer = _pendingRequests.remove(fallbackId);
      }

      if (completer == null) {
        if (_isBusinessPushMessage(decoded)) {
          _wsMessageController.add(rawMessage);
          return;
        }
        AppLogger.debug('Unmatched WebSocket response: $decoded');
        return;
      }
      if (!completer.isCompleted) {
        completer.complete(decoded);
      }
    } catch (error) {
      _completePendingWithError(
        error is AppException
            ? error
            : AppException.http(500, 'WebSocket response parse error: $error'),
      );
    }
  }

  bool _isBusinessPushMessage(Map<String, dynamic> decoded) {
    final type = decoded['type']?.toString();
    return type == 'APPEAL_STATUS_CHANGED' ||
        type == 'PAYMENT_STATUS_CHANGED' ||
        type == 'ASYNC_OPERATION_FAILED';
  }

  void _completePendingWithError(Object error) {
    final pending = Map<String, Completer<Map<String, dynamic>>>.from(
      _pendingRequests,
    );
    _pendingRequests.clear();
    for (final completer in pending.values) {
      if (!completer.isCompleted) {
        completer.completeError(error);
      }
    }
  }

  String _sanitizeWsUrl(String value) {
    return value.replaceAll(RegExp(r'(ws_ticket)=[^&]+'), r'$1=***');
  }

  void closeWebSocket({bool manual = true}) {
    _wsRevision++;
    _manualWsClose = manual;
    if (manual) {
      _refreshOnReconnect = false;
      _reconnectAttempts = 0;
      _reconnectFailureReported = false;
    }
    _reconnectTimer?.cancel();
    _reconnectTimer = null;
    _isReconnecting = false;
    final channel = _wsChannel;

    channel?.sink.close();
    _wsSubscription?.cancel();
    _completePendingWithError(AppException.http(500, 'WebSocket closed'));
    if (kDebugMode) {
      AppLogger.debug('[WebSocket closed] ${_sanitizeWsUrl(_wsUrl ?? '')}');
    }
    _wsChannel = null;
    _wsSubscription = null;
    _wsUrl = null;
  }
}
