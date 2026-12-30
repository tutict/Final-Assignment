import { useState } from 'react';
import { Navigate, useLocation, useNavigate } from 'react-router-dom';
import { useAuth } from '../../auth/AuthContext';
import { homePathForRole } from '../../config/navigation';
import LocalCaptcha from '../../components/LocalCaptcha';
import Modal from '../../components/Modal';

type LoginMode = 'login' | 'register';

interface LoginForm {
  username: string;
  password: string;
  confirmPassword: string;
}

const MIN_PASSWORD_LENGTH = 8;

export default function LoginPage() {
  const { login, register, isAuthenticated, userRole, loading } = useAuth();
  const [mode, setMode] = useState<LoginMode>('login');
  const [form, setForm] = useState<LoginForm>({
    username: '',
    password: '',
    confirmPassword: '',
  });
  const [error, setError] = useState('');
  // 注册前的本地验证码弹窗。
  const [captchaOpen, setCaptchaOpen] = useState(false);
  const [captchaVerified, setCaptchaVerified] = useState(false);
  const location = useLocation();
  const navigate = useNavigate();

  const [recoveryHelpOpen, setRecoveryHelpOpen] = useState(false);

  if (isAuthenticated) {
    return <Navigate to={homePathForRole(userRole)} replace />;
  }

  const handleChange = (key: keyof LoginForm, value: string) => {
    setForm((prev) => ({ ...prev, [key]: value }));
  };

  const switchMode = (next: LoginMode) => {
    if (next === mode) return;
    setMode(next);
    setCaptchaVerified(false);
    setError('');
    setForm((prev) => ({ ...prev, password: '', confirmPassword: '' }));
  };

  const handleSubmit = async (event: React.FormEvent) => {
    event.preventDefault();
    setError('');

    if (!form.username) {
      setError('请输入邮箱或用户名');
      return;
    }

    if (mode === 'register') {
      if (!form.password) {
        setError('请输入密码');
        return;
      }
      if (form.password.length < MIN_PASSWORD_LENGTH) {
        setError('密码长度至少 8 位');
        return;
      }
      if(form.password.length>100||new TextEncoder().encode(form.password).length>72) {
        setError('密码最多100个字符，UTF-8编码不能超过72字节');
        return;
      }
      if (form.password !== form.confirmPassword) {
        setError('两次密码输入不一致');
        return;
      }
      // 对齐 Flutter：注册前先校验本地验证码
      if (!captchaVerified) {
        setCaptchaOpen(true);
        return;
      }
      const result = await register({
        username: form.username,
        password: form.password,
      });
      if (!result.ok) {
        setError(result.message || '注册失败');
        setCaptchaVerified(false);
        return;
      }
      // 注册成功后重置验证码状态，避免下次注册跳过
      setCaptchaVerified(false);
    }

    if (!form.password) {
      setError('请输入密码');
      return;
    }

    const result = await login(form.username, form.password);
    if (!result.ok) {
      setError(result.message || '登录失败');
      return;
    }

    const storedRole = localStorage.getItem('userRole') || userRole;
    const from = (location.state as { from?: { pathname?: string } } | null)?.from?.pathname;
    const redirectTo = from || homePathForRole(storedRole);
    navigate(redirectTo, { replace: true });
  };

  const handleCaptchaClose = (successCaptcha: boolean) => {
    setCaptchaOpen(false);
    if (successCaptcha) {
      setCaptchaVerified(true);
      setError('');
    }
  };

  const submitLabel = mode === 'login' ? '登录' : '注册并登录';

  return (
    <div className="login-page">
      <div className="login-card">
        <div className="login-brand">
          <div className="brand-mark">TA</div>
          <div>
            <h1>交通违法处理系统</h1>
            <p>智能合规 · 智慧服务 · 协同治理</p>
          </div>
        </div>
        <div className="login-tabs">
          <button
            type="button"
            className={mode === 'login' ? 'active' : ''}
            onClick={() => switchMode('login')}
          >
            登录
          </button>
          <button
            type="button"
            className={mode === 'register' ? 'active' : ''}
            onClick={() => switchMode('register')}
          >
            注册
          </button>
        </div>
        <form onSubmit={handleSubmit} className="login-form">
          <label>
            邮箱 / 用户名
            <input
              type="text"
              value={form.username}
              onChange={(event) => handleChange('username', event.target.value)}
              placeholder="请输入邮箱或用户名"
              autoComplete="username"
            />
          </label>
          <label>
            密码
            <input
              type="password"
              value={form.password}
              onChange={(event) => handleChange('password', event.target.value)}
              placeholder="请输入密码"
              autoComplete={mode === 'register' ? 'new-password' : 'current-password'}
            />
          </label>
          {mode === 'register' ? (
            <label>
              确认密码
              <input
                type="password"
                value={form.confirmPassword}
                onChange={(event) => handleChange('confirmPassword', event.target.value)}
                placeholder="再次输入密码"
                autoComplete="new-password"
              />
            </label>
          ) : null}
          {error ? <div className="form-error" role="alert">{error}</div> : null}
          <button type="submit" className="primary" disabled={loading}>
            {loading ? '处理中...' : submitLabel}
          </button>
        </form>
        <div className="login-links">
          <button type="button" className="link-button" onClick={() => setRecoveryHelpOpen(true)}>
            忘记密码
          </button>
        </div>
      </div>
      <LocalCaptcha isOpen={captchaOpen} onClose={handleCaptchaClose} />
      <Modal
        isOpen={recoveryHelpOpen}
        title="忘记密码"
        onClose={() => setRecoveryHelpOpen(false)}
        footerActions={
          <div className="modal-actions">
            <button
              type="button"
              className="primary"
              onClick={() => setRecoveryHelpOpen(false)}
            >
              返回登录
            </button>
          </div>
        }
      >
        <p>请联系系统管理员申请重置密码，并提供你的用户名，由管理员核实身份后处理。</p>
        <p>重置完成后返回此页面，使用管理员提供的新密码登录。已能登录的用户可在个人资料中修改密码。</p>
      </Modal>
    </div>
  );
}
