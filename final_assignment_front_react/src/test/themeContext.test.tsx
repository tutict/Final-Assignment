import { afterEach, describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { ThemeProvider, useTheme } from '../theme/ThemeContext';

function ThemeControls() {
  const { theme, palette, toggleTheme, setPalette } = useTheme();
  return (
    <>
      <output>{theme}:{palette}</output>
      <button onClick={toggleTheme}>切换主题</button>
      <button onClick={() => setPalette('Traffic')}>交通主题</button>
    </>
  );
}

afterEach(() => {
  vi.restoreAllMocks();
  document.documentElement.removeAttribute('data-theme');
  document.documentElement.removeAttribute('data-palette');
});

describe('optional theme preferences', () => {
  it('renders a usable theme when preference reads are denied', () => {
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => {
      throw new DOMException('Storage is unavailable', 'SecurityError');
    });

    expect(() => render(<ThemeProvider><ThemeControls /></ThemeProvider>)).not.toThrow();
    expect(screen.getByText('light:Basic')).toBeInTheDocument();
    expect(document.documentElement).toHaveAttribute('data-theme', 'light');
  });

  it('keeps theme controls usable when saving preferences fails', async () => {
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => {
      throw new DOMException('Storage is full', 'QuotaExceededError');
    });
    const user = userEvent.setup();

    expect(() => render(<ThemeProvider><ThemeControls /></ThemeProvider>)).not.toThrow();
    await user.click(screen.getByRole('button', { name: '切换主题' }));
    await user.click(screen.getByRole('button', { name: '交通主题' }));
    expect(screen.getByText('dark:Traffic')).toBeInTheDocument();
    expect(document.documentElement).toHaveAttribute('data-palette', 'traffic');
    expect(document.documentElement).toHaveAttribute('data-theme', 'dark');
  });

  it('restores the persisted palette and legacy mode without changing storage keys', () => {
    localStorage.setItem('selectedStyle', 'Material');
    localStorage.setItem('appTheme', 'dark');
    render(<ThemeProvider><ThemeControls /></ThemeProvider>);

    expect(screen.getByText('dark:Material')).toBeInTheDocument();
    expect(localStorage.getItem('isDarkMode')).toBe('true');
    expect(document.documentElement).toHaveAttribute('data-palette', 'material');
  });
});
