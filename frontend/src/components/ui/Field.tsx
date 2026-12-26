'use client';

import {
  ComponentPropsWithoutRef,
  ReactNode,
  useId,
} from 'react';

interface FieldProps {
  label: ReactNode;
  hint?: ReactNode;
  error?: string | null;
  /** Ẩn nhãn khỏi mắt nhưng vẫn đọc được bằng trình đọc màn hình, dùng trong bảng đã có tiêu đề cột. */
  hideLabel?: boolean;
  className?: string;
}

function useFieldIds(hint: ReactNode, error?: string | null) {
  const id = useId();
  const hintId = hint ? `${id}-hint` : undefined;
  const errorId = error ? `${id}-error` : undefined;
  return { id, hintId, errorId, describedBy: [errorId, hintId].filter(Boolean).join(' ') || undefined };
}

function FieldFrame({
  id,
  hintId,
  errorId,
  label,
  hint,
  error,
  hideLabel,
  required,
  className,
  children,
}: FieldProps & { id: string; hintId?: string; errorId?: string; required?: boolean; children: ReactNode }) {
  return (
    <div className={className}>
      <label htmlFor={id} className={hideLabel ? 'sr-only' : 'field-label'}>
        {label}
        {!required && !hideLabel && <span className="font-normal text-ink-soft"> (không bắt buộc)</span>}
      </label>
      {children}
      {error && (
        <p id={errorId} className="field-error">
          {error}
        </p>
      )}
      {hint && (
        <p id={hintId} className="field-hint">
          {hint}
        </p>
      )}
    </div>
  );
}

export function TextField({
  label,
  hint,
  error,
  hideLabel,
  className,
  numeric,
  ...input
}: FieldProps & { numeric?: boolean } & Omit<ComponentPropsWithoutRef<'input'>, 'className' | 'id'>) {
  const { id, hintId, errorId, describedBy } = useFieldIds(hint, error);
  return (
    <FieldFrame {...{ id, hintId, errorId, label, hint, error, hideLabel, className }} required={input.required}>
      <input
        {...input}
        id={id}
        className={numeric ? 'input input-num' : 'input'}
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy}
      />
    </FieldFrame>
  );
}

export function SelectField({
  label,
  hint,
  error,
  hideLabel,
  className,
  children,
  ...select
}: FieldProps & Omit<ComponentPropsWithoutRef<'select'>, 'className' | 'id'>) {
  const { id, hintId, errorId, describedBy } = useFieldIds(hint, error);
  return (
    <FieldFrame {...{ id, hintId, errorId, label, hint, error, hideLabel, className }} required={select.required}>
      <select
        {...select}
        id={id}
        className="input"
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy}
      >
        {children}
      </select>
    </FieldFrame>
  );
}

export function TextAreaField({
  label,
  hint,
  error,
  hideLabel,
  className,
  ...textarea
}: FieldProps & Omit<ComponentPropsWithoutRef<'textarea'>, 'className' | 'id'>) {
  const { id, hintId, errorId, describedBy } = useFieldIds(hint, error);
  return (
    <FieldFrame {...{ id, hintId, errorId, label, hint, error, hideLabel, className }} required={textarea.required}>
      <textarea
        rows={3}
        {...textarea}
        id={id}
        className="input"
        aria-invalid={error ? true : undefined}
        aria-describedby={describedBy}
      />
    </FieldFrame>
  );
}

/** Ô lọc: nhãn luôn hiện, không ghi "không bắt buộc". */
export function FilterSelect({
  label,
  children,
  ...select
}: { label: string } & Omit<ComponentPropsWithoutRef<'select'>, 'className' | 'id'>) {
  const id = useId();
  return (
    <div>
      <label htmlFor={id} className="field-label">
        {label}
      </label>
      <select {...select} id={id} className="input">
        {children}
      </select>
    </div>
  );
}

export function FilterInput({
  label,
  error,
  ...input
}: { label: string; error?: string | null } & Omit<ComponentPropsWithoutRef<'input'>, 'className' | 'id'>) {
  const id = useId();
  return (
    <div>
      <label htmlFor={id} className="field-label">
        {label}
      </label>
      <input
        {...input}
        id={id}
        className="input"
        aria-invalid={error ? true : undefined}
        aria-describedby={error ? `${id}-error` : undefined}
      />
      {error && (
        <p id={`${id}-error`} className="field-error">
          {error}
        </p>
      )}
    </div>
  );
}
