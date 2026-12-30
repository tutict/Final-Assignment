export const OFFENSE_PROCESS_STATUSES = [
  'Unprocessed',
  'Processing',
  'Processed',
  'Appealing',
  'Appeal_Approved',
  'Appeal_Rejected',
  'Cancelled',
] as const;
export const FINE_PAYMENT_STATUSES = ['Unpaid', 'Partial', 'Paid', 'Overdue', 'Waived'] as const;
export const PHONE_PATTERN = /^1[3-9]\d{9}$/;
export const ID_CARD_PATTERN = /^\d{17}[\dXx]$/;
export const EMAIL_PATTERN = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
export const LICENSE_PLATE_PATTERN = /^[\u4e00-\u9fa5][A-Za-z0-9]{5,7}$/;
