import { expect, it } from 'vitest';
import { isFineSettled } from '../utils/statusLabels';

it.each([
  ['Unpaid',false],['Partial',false],['Overdue',false],['Paid',true],['Waived',true],
  ['Success',true],['已支付',true],['Unknown',false],['NOTPAID',false],['',false],
])('fine status %s has settled=%s',(status,settled)=>expect(isFineSettled(status)).toBe(settled));
