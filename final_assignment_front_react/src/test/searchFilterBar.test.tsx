import type { ComponentProps } from 'react';
import { describe, expect, it } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import SearchFilterBar from '../components/SearchFilterBar';

function renderSearch(overrides: Partial<ComponentProps<typeof SearchFilterBar>> = {}) {
  const submissions: string[] = [];
  render(
    <SearchFilterBar
      options={[
        { value: 'username', label: '按用户名', hint: '输入用户名' },
        { value: 'time-range', label: '按时间范围', hint: '选择日期' },
      ]}
      selectedType="username"
      onTypeChange={() => {}}
      textValue="测试"
      onTextChange={() => {}}
      startDate=""
      endDate=""
      onStartDateChange={() => {}}
      onEndDateChange={() => {}}
      onSearch={() => submissions.push('submitted')}
      onClear={() => {}}
      {...overrides}
    />
  );
  return submissions;
}

describe('search submission boundaries', () => {
  it('does not submit Enter while a Chinese input composition is active', () => {
    const submissions = renderSearch();
    const input = screen.getByRole('textbox');
    fireEvent.compositionStart(input);
    fireEvent.keyDown(input, { key: 'Enter', isComposing: true, keyCode: 229 });
    expect(submissions).toEqual([]);

    fireEvent.compositionEnd(input);
    fireEvent.keyDown(input, { key: 'Enter', keyCode: 13 });
    expect(submissions).toEqual(['submitted']);
  });

  it('also ignores the IME Enter event with legacy keyCode 229', () => {
    const submissions = renderSearch();
    fireEvent.keyDown(screen.getByRole('textbox'), { key: 'Enter', keyCode: 229 });
    expect(submissions).toEqual([]);
  });

  it('explains an incomplete date pair before dispatching search', async () => {
    const submissions = renderSearch({ selectedType: 'time-range', startDate: '2026-11-29' });
    await userEvent.setup().click(screen.getByRole('button', { name: '检索' }));
    expect(submissions).toEqual([]);
    expect(screen.getByRole('alert')).toHaveTextContent(/开始日期.*结束日期/);
  });

  it('explains a reversed range before dispatching search', async () => {
    const submissions = renderSearch({ selectedType: 'time-range', startDate: '2026-11-29', endDate: '2026-11-28' });
    await userEvent.setup().click(screen.getByRole('button', { name: '检索' }));
    expect(submissions).toEqual([]);
    expect(screen.getByRole('alert')).toHaveTextContent(/结束日期.*开始日期/);
  });

  it('retains the existing unfiltered-list behavior for an empty date pair', async () => {
    const submissions = renderSearch({ selectedType: 'time-range' });
    await userEvent.setup().click(screen.getByRole('button', { name: '检索' }));
    expect(submissions).toEqual(['submitted']);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
  });
});
