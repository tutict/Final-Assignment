import { describe, expect, it } from 'vitest';
import { getLoginErrorMessage } from '../utils/loginErrors';

describe('login error messages', () => {
  const httpError = (status: number, data = {}) => ({ isAxiosError: true, message: `Request failed with status code ${status}`, response: { status, data } });
  it('explains invalid credentials in the login context', () => {
    expect(getLoginErrorMessage(httpError(401, { message: 'Please login first' }))).toBe('用户名或密码错误');
  });
  it('uses ApiResponse.message for other business errors', () => {
    expect(getLoginErrorMessage(httpError(403, { message: '账号已被停用' }))).toBe('账号已被停用');
  });
  it('distinguishes unavailable services and network errors', () => {
    expect(getLoginErrorMessage(httpError(503))).toContain('登录服务暂时不可用');
    expect(getLoginErrorMessage({ isAxiosError: true, message: 'Network Error' })).toContain('无法连接登录服务');
  });
  it('preserves errors from unsuccessful login response bodies', () => {
    expect(getLoginErrorMessage(new Error('登录失败'))).toBe('登录失败');
  });
});
