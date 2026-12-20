import { isAxiosError } from 'axios';

export function getLoginErrorMessage(error: unknown): string {
  if (isAxiosError(error)) {
    if (error.response?.status === 401) return '用户名或密码错误';
    if (error.response && error.response.status >= 500) return '登录服务暂时不可用，请稍后重试';
    if (!error.response) return '无法连接登录服务，请检查网络后重试';
    const data = error.response.data as { message?: unknown; error?: unknown } | undefined;
    const message = data?.message || data?.error;
    if (typeof message === 'string' && message.trim()) return message;
    return '登录失败，请稍后重试';
  }
  return error instanceof Error && error.message ? error.message : '登录失败';
}
