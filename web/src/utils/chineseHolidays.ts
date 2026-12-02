export type ChineseCalendarBadge = '休' | null;

export interface ChineseCalendarMeta {
  /** 法定节假日或普通休息日。 */
  isRestDay: boolean;
  /** 国务院公布的法定节假日，区别于普通周末。 */
  isStatutoryHoliday: boolean;
  badge: ChineseCalendarBadge;
  name?: string;
}

type HolidayRange = [startDate: string, endDate: string, name: string];

/**
 * 中国法定节假日按国务院年度安排维护。这里先内置近期已公布的日期；
 * 未覆盖到的年份仍会正常标记周末，避免依赖外部接口导致页面不可用。
 */
const HOLIDAY_RANGES: HolidayRange[] = [
  ['2025-01-01', '2025-01-01', '元旦'],
  ['2025-01-28', '2025-02-04', '春节'],
  ['2025-04-04', '2025-04-06', '清明节'],
  ['2025-05-01', '2025-05-05', '劳动节'],
  ['2025-05-31', '2025-06-02', '端午节'],
  ['2025-10-01', '2025-10-08', '国庆节、中秋节'],

  ['2026-01-01', '2026-01-03', '元旦'],
  ['2026-02-15', '2026-02-22', '春节'],
  ['2026-04-04', '2026-04-06', '清明节'],
  ['2026-05-01', '2026-05-05', '劳动节'],
  ['2026-06-19', '2026-06-21', '端午节'],
  ['2026-09-25', '2026-09-27', '中秋节'],
  ['2026-10-01', '2026-10-07', '国庆节']
];

function isoDate(date: Date): string {
  const year = date.getFullYear();
  const month = String(date.getMonth() + 1).padStart(2, '0');
  const day = String(date.getDate()).padStart(2, '0');
  return year + '-' + month + '-' + day;
}

const STATUTORY_HOLIDAYS = new Map<string, string>(
  HOLIDAY_RANGES.flatMap(([startDate, endDate, name]): Array<[string, string]> => {
    const start = new Date(startDate + 'T00:00:00');
    const end = new Date(endDate + 'T00:00:00');
    const values: Array<[string, string]> = [];
    for (const date = new Date(start); date <= end; date.setDate(date.getDate() + 1)) {
      values.push([isoDate(date), name]);
    }
    return values;
  })
);

/** 返回本地日期的中国休市/休息信息；浏览器本地时间即应用展示时间。 */
export function getChineseCalendarMeta(date: Date): ChineseCalendarMeta {
  const holidayName = STATUTORY_HOLIDAYS.get(isoDate(date));
  const isWeekend = date.getDay() === 0 || date.getDay() === 6;

  if (holidayName) {
    return {
      isRestDay: true,
      isStatutoryHoliday: true,
      badge: '休',
      name: holidayName
    };
  }

  if (isWeekend) {
    return {
      isRestDay: true,
      isStatutoryHoliday: false,
      badge: '休',
      name: '周末'
    };
  }

  return {
    isRestDay: false,
    isStatutoryHoliday: false,
    badge: null
  };
}
