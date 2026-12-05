/** 技术指标计算工具：全部为纯函数，输出与输入同长度，数据不足周期处为 null。 */

/**
 * 简单移动平均线（SMA）。
 * 窗口内任一值为 null 时结果为 null，避免缺口跨段平均产生假信号；
 * 收盘价缺失（如停牌/派生桶缺数据）时均线断开而不是补零。
 */
export function sma(values: Array<number | null>, period: number): Array<number | null> {
  if (period <= 0 || !Number.isFinite(period)) return values.map(() => null);
  const result: Array<number | null> = new Array(values.length).fill(null);
  const window: number[] = [];
  let sum = 0;
  for (let index = 0; index < values.length; index += 1) {
    const value = values[index];
    if (value === null || !Number.isFinite(value)) {
      // 空值截断窗口：K 线缺口两侧不共享同一段均值。
      window.length = 0;
      sum = 0;
      continue;
    }
    window.push(value);
    sum += value;
    if (window.length > period) {
      sum -= window.shift() as number;
    }
    if (window.length === period) {
      result[index] = sum / period;
    }
  }
  return result;
}

/**
 * 指数移动平均线（EMA）。
 * 以首个有效值作种子；K 线缺口处重置序列，避免跨缺口平滑失真。
 */
export function ema(values: Array<number | null>, period: number): Array<number | null> {
  if (period <= 0 || !Number.isFinite(period)) return values.map(() => null);
  const result: Array<number | null> = new Array(values.length).fill(null);
  const k = 2 / (period + 1);
  let prev: number | null = null;
  let warmup: number[] = [];
  for (let index = 0; index < values.length; index += 1) {
    const value = values[index];
    if (value === null || !Number.isFinite(value)) {
      // 与 SMA 口径一致：缺口清空预热窗口并重置递推。
      prev = null;
      warmup = [];
      continue;
    }
    if (warmup.length < period) {
      // 预热：收满 period 个值后以窗口均值作种子，避免首值种子造成早期值失真。
      warmup.push(value);
      if (warmup.length === period) {
        prev = warmup.reduce((acc, item) => acc + item, 0) / period;
        result[index] = prev;
      }
      continue;
    }
    // 预热完成后 prev 必为数值；显式收窄满足类型检查。
    const seed = prev;
    if (seed === null) {
      prev = null;
      continue;
    }
    prev = value * k + seed * (1 - k);
    result[index] = prev;
  }
  return result;
}

export interface BollBand {
  mid: number | null;
  upper: number | null;
  lower: number | null;
}

/**
 * 布林带（BOLL，默认 N=20, K=2）：中轨为 SMA，上下轨为中轨 ± K 倍总体标准差。
 * 标准差用与 SMA 相同的滑窗口径（缺口清空重算），保证三轨同源一致。
 */
export function boll(values: Array<number | null>, period = 20, mult = 2): Array<BollBand> {
  const mids = sma(values, period);
  const result: Array<BollBand> = new Array(values.length).fill(null)
    .map(() => ({ mid: null, upper: null, lower: null }));
  const window: number[] = [];
  for (let index = 0; index < values.length; index += 1) {
    const value = values[index];
    if (value === null || !Number.isFinite(value)) {
      window.length = 0;
      continue;
    }
    window.push(value);
    if (window.length > period) window.shift();
    const mid = mids[index];
    if (window.length === period && mid !== null) {
      const variance = window.reduce((acc, item) => acc + (item - mid) ** 2, 0) / period;
      const std = Math.sqrt(variance);
      result[index] = { mid, upper: mid + mult * std, lower: mid - mult * std };
    }
  }
  return result;
}

export interface MacdResult {
  dif: Array<number | null>;
  dea: Array<number | null>;
  hist: Array<number | null>;
}

/**
 * MACD（默认 12/26/9）：DIF = EMA12 - EMA26，DEA = EMA(DIF, 9)，
 * 柱 = (DIF - DEA) * 2（国内行情软件口径；国际口径不含 2 倍系数）。
 */
export function macd(values: Array<number | null>, fast = 12, slow = 26, signal = 9): MacdResult {
  const emaFast = ema(values, fast);
  const emaSlow = ema(values, slow);
  const dif = values.map((_, index) => {
    const fastValue = emaFast[index];
    const slowValue = emaSlow[index];
    return fastValue !== null && slowValue !== null ? fastValue - slowValue : null;
  });
  const dea = ema(dif, signal);
  const hist = dif.map((difValue, index) => {
    const deaValue = dea[index];
    return difValue !== null && deaValue !== null ? (difValue - deaValue) * 2 : null;
  });
  return { dif, dea, hist };
}

/**
 * RSI（Wilder 平滑，默认 N=14）。
 * 首期用简单均值做种子，之后按 Wilder 递推；全无波动时按惯例输出 100。
 */
export function rsi(values: Array<number | null>, period = 14): Array<number | null> {
  const result: Array<number | null> = new Array(values.length).fill(null);
  let avgGain: number | null = null;
  let avgLoss: number | null = null;
  const gains: number[] = [];
  const losses: number[] = [];
  for (let index = 1; index < values.length; index += 1) {
    const prev = values[index - 1];
    const current = values[index];
    if (prev === null || current === null || !Number.isFinite(prev) || !Number.isFinite(current)) {
      // 缺口重置：涨跌均值不跨缺口递推。
      avgGain = null;
      avgLoss = null;
      gains.length = 0;
      losses.length = 0;
      continue;
    }
    const change = current - prev;
    const gain = Math.max(change, 0);
    const loss = Math.max(-change, 0);
    if (avgGain === null || avgLoss === null) {
      gains.push(gain);
      losses.push(loss);
      if (gains.length === period) {
        avgGain = gains.reduce((acc, item) => acc + item, 0) / period;
        avgLoss = losses.reduce((acc, item) => acc + item, 0) / period;
        result[index] = avgGain + avgLoss === 0 ? 100 : 100 * avgGain / (avgGain + avgLoss);
      }
    } else {
      avgGain = (avgGain * (period - 1) + gain) / period;
      avgLoss = (avgLoss * (period - 1) + loss) / period;
      result[index] = avgGain + avgLoss === 0 ? 100 : 100 * avgGain / (avgGain + avgLoss);
    }
  }
  return result;
}

export interface KdjResult {
  k: Array<number | null>;
  d: Array<number | null>;
  j: Array<number | null>;
}

/**
 * KDJ（国内口径，默认 9,3,3）。
 * RSV = (C - Ln) / (Hn - Ln) * 100；K、D 按 SMA(X, 3, 1) 递推（首值 50 种子）；
 * J = 3K - 2D。高/低/收任一缺失即断开重算。
 */
export function kdj(
  highs: Array<number | null>,
  lows: Array<number | null>,
  closes: Array<number | null>,
  n = 9,
  m1 = 3,
  m2 = 3
): KdjResult {
  const length = closes.length;
  const kLine: Array<number | null> = new Array(length).fill(null);
  const dLine: Array<number | null> = new Array(length).fill(null);
  const jLine: Array<number | null> = new Array(length).fill(null);
  let prevK: number | null = null;
  let prevD: number | null = null;
  const winH: number[] = [];
  const winL: number[] = [];
  const winC: number[] = [];
  for (let index = 0; index < length; index += 1) {
    const high = highs[index];
    const low = lows[index];
    const close = closes[index];
    if (high === null || low === null || close === null
        || !Number.isFinite(high) || !Number.isFinite(low) || !Number.isFinite(close)) {
      winH.length = 0;
      winL.length = 0;
      winC.length = 0;
      prevK = null;
      prevD = null;
      continue;
    }
    winH.push(high);
    winL.push(low);
    winC.push(close);
    if (winH.length > n) {
      winH.shift();
      winL.shift();
      winC.shift();
    }
    if (winH.length < n) continue;
    const highest = Math.max(...winH);
    const lowest = Math.min(...winL);
    const rsv = highest === lowest ? 50 : (close - lowest) / (highest - lowest) * 100;
    prevK = prevK === null ? (rsv + 50 * (m1 - 1)) / m1 : (rsv * 1 + prevK * (m1 - 1)) / m1;
    prevD = prevD === null ? (prevK + 50 * (m2 - 1)) / m2 : (prevK * 1 + prevD * (m2 - 1)) / m2;
    kLine[index] = prevK;
    dLine[index] = prevD;
    jLine[index] = 3 * prevK - 2 * prevD;
  }
  return { k: kLine, d: dLine, j: jLine };
}
