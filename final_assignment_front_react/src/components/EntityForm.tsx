import type { EntityField } from '../config/entityTypes';
import { fromInputDateTime, toInputDateTime } from '../utils/format';
import { resolveFieldLabel } from '../config/fieldLabels';
import { getStatusLabel } from '../utils/statusLabels';
import { getValueLabel } from '../utils/valueLabels';

function getInputType(type: string | undefined, name: string): string {
  if (type === 'select') return 'select';
  if (type === 'bool') return 'checkbox';
  if (type === 'int' || type === 'double') return 'number';
  if (type === 'DateTime') return 'datetime-local';
  if (type === 'Date') return 'date';
  if (name.toLowerCase().includes('email')) return 'email';
  if (name.toLowerCase().includes('password')) return 'password';
  return 'text';
}

function isMultiline(name: string): boolean {
  const markers = ['description', 'remarks', 'reason', 'content', 'address', 'result', 'opinion'];
  return markers.some((marker) => name.toLowerCase().includes(marker));
}

export function validateEntityForm(
  fields: EntityField[],
  values: Record<string, unknown> = {}
): Record<string, string> {
  const errors: Record<string, string> = {};

  fields.forEach((field) => {
    const validation = field.validation;
    if (!validation) return;

    const label = resolveFieldLabel(field.name, field.label);
    const value = values?.[field.name];
    const isEmpty = value === undefined || value === null || value === '';

    if (validation.required && (isEmpty || (typeof value === 'string' && !value.trim()))) {
      errors[field.name] = `${label}为必填项`;
      return;
    }

    if (isEmpty) return;

    if (validation.pattern) {
      validation.pattern.lastIndex = 0;
      if (!validation.pattern.test(String(value))) {
        errors[field.name] = validation.message ?? `${label}格式不正确`;
        return;
      }
    }

    if (validation.enum) {
      const allowedValues = validation.enum.map(String);
      if (!allowedValues.includes(String(value))) {
        errors[field.name] = validation.message ?? `${label}取值无效`;
        return;
      }
    }

    if (validation.minLength !== undefined || validation.maxLength !== undefined) {
      const length = String(value).length;
      if (validation.minLength !== undefined && length < validation.minLength) {
        errors[field.name] = validation.message ?? `${label}长度不能少于${validation.minLength}个字符`;
        return;
      }
      if (validation.maxLength !== undefined && length > validation.maxLength) {
        errors[field.name] = validation.message ?? `${label}长度不能超过${validation.maxLength}个字符`;
        return;
      }
    }

    if (validation.min !== undefined || validation.max !== undefined) {
      const numericValue = Number(value);
      if (Number.isNaN(numericValue)) {
        errors[field.name] = validation.message ?? `${label}须为数字`;
        return;
      }

      if (validation.min !== undefined && numericValue < validation.min) {
        errors[field.name] = validation.message ?? `${label}超出范围`;
        return;
      }

      if (validation.max !== undefined && numericValue > validation.max) {
        errors[field.name] = validation.message ?? `${label}超出范围`;
      }
    }
  });

  return errors;
}

interface EntityFormProps {
  fields: EntityField[];
  value: Record<string, unknown>;
  onChange: (name: string, value: unknown) => void;
  disabledFields?: string[];
  fieldErrors?: Record<string, string>;
}

export default function EntityForm({
  fields,
  value,
  onChange,
  disabledFields,
  fieldErrors = {},
}: EntityFormProps) {
  return (
    <div className="form-grid">
      {fields.map((field) => {
        const label = resolveFieldLabel(field.name, field.label);
        const type = field.type || 'String';
        const inputType = getInputType(type, field.name);
        const isDisabled = field.readOnly || disabledFields?.includes(field.name);
        const options = field.options || field.validation?.enum || [];
        const isSelect = inputType === 'select' || options.length > 0;
        const error = fieldErrors[field.name];
        const errorId = `${field.name}-error`;
        const rawValue = value?.[field.name];
        const renderedValue =
          inputType === 'datetime-local'
            ? toInputDateTime(rawValue)
            : inputType === 'date'
              ? String(rawValue ?? '').slice(0,10)
            : inputType === 'checkbox'
              ? Boolean(rawValue)
              : (rawValue ?? '');

        return (
          <label key={field.name} className="form-field">
            <span>
              {label}
              {field.validation?.required ? " 必填" : ""}
            </span>
            {inputType === 'checkbox' ? (
              <input
                type="checkbox"
                checked={Boolean(renderedValue)}
                onChange={(event) => onChange(field.name, event.target.checked)}
                disabled={isDisabled}
                aria-invalid={Boolean(error)}
                aria-required={Boolean(field.validation?.required)}
                aria-describedby={error ? errorId : undefined}
              />
            ) : isSelect ? (
              <select
                value={renderedValue as string}
                onChange={(event) => onChange(field.name, event.target.value)}
                disabled={isDisabled}
                aria-invalid={Boolean(error)}
                aria-required={Boolean(field.validation?.required)}
                aria-describedby={error ? errorId : undefined}
              >
                <option value="">请选择</option>
                {options.map((option) => {
                  const statusLabel = getStatusLabel(option, field.name);
                  const shown = statusLabel === String(option) ? getValueLabel(field.name, option) : statusLabel;
                  return (
                    <option key={String(option)} value={option}>
                      {shown}
                    </option>
                  );
                })}
              </select>
            ) : isMultiline(field.name) ? (
              <textarea
                value={renderedValue as string}
                onChange={(event) => onChange(field.name, event.target.value)}
                disabled={isDisabled}
                rows={3}
                aria-invalid={Boolean(error)}
                aria-required={Boolean(field.validation?.required)}
                aria-describedby={error ? errorId : undefined}
              />
            ) : (
              <input
                type={inputType}
                autoComplete={inputType === 'password' ? 'new-password' : undefined}
                value={renderedValue as string | number | readonly string[]}
                onChange={(event) => {
                  let nextValue: unknown;
                  if (inputType === 'datetime-local') {
                    nextValue = fromInputDateTime(event.target.value);
                  } else if (inputType === 'number') {
                    nextValue = event.target.value === '' ? null : Number(event.target.value);
                  } else {
                    nextValue = event.target.value;
                  }
                  onChange(field.name, nextValue);
                }}
                disabled={isDisabled}
                aria-invalid={Boolean(error)}
                aria-required={Boolean(field.validation?.required)}
                aria-describedby={error ? errorId : undefined}
              />
            )}
            {error ? (
              <small id={errorId} className="field-error">
                {error}
              </small>
            ) : null}
          </label>
        );
      })}
    </div>
  );
}
