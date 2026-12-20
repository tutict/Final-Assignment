import { describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import EntityForm, { validateEntityForm } from '../components/EntityForm';
import { entityConfigs } from '../config/entities';

describe('driver enum inputs', () => {
  it('uses Chinese labels and canonical API values', () => {
    const fields = entityConfigs.drivers.fields.filter((field) => ['gender', 'status'].includes(field.name));
    render(<EntityForm fields={fields} value={{ gender: 'Male', status: 'Active' }} onChange={vi.fn()} />);
    expect(screen.getByRole('combobox', { name: '性别' })).toHaveValue('Male');
    expect(screen.getByRole('option', { name: '男' })).toHaveValue('Male');
    expect(screen.getByRole('option', { name: '女' })).toHaveValue('Female');
    expect(screen.getByRole('option', { name: '正常' })).toHaveValue('Active');
    expect(validateEntityForm(fields, { gender: '男', status: '正常' })).toHaveProperty('gender');
    expect(validateEntityForm(fields, { gender: 'Female', status: 'Suspended' })).toEqual({});
    expect(validateEntityForm(fields, {})).toEqual({});
  });
});
