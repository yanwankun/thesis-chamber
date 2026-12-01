import type { ComponentPublicInstance, Directive } from 'vue';

interface VueHostElement extends HTMLElement {
  __vueParentComponent?: {
    proxy?: ComponentPublicInstance;
  };
}

interface HoverPoint {
  x: number;
  y: number;
}

interface HoverRectangle {
  left: number;
  top: number;
  right: number;
  bottom: number;
}

interface HoverDismissState {
  timer: number | null;
  lastPointer: HoverPoint | null;
  handleEnter: (event: PointerEvent) => void;
  handleLeave: (event: PointerEvent) => void;
  handleMove: (event: PointerEvent) => void;
  close: () => void;
}

const CLOSE_DELAY_MS = 150;
const states = new WeakMap<HTMLElement, HoverDismissState>();

function toRectangle(rect: DOMRect): HoverRectangle {
  return { left: rect.left, top: rect.top, right: rect.right, bottom: rect.bottom };
}

function rectangleGap(from: DOMRect, to: DOMRect): number {
  const dx = Math.max(from.left - to.right, to.left - from.right, 0);
  const dy = Math.max(from.top - to.bottom, to.top - from.bottom, 0);
  return Math.hypot(dx, dy);
}

function visiblePopper(element: HTMLElement): Element | null {
  const root = element.getBoundingClientRect();
  const candidates = Array.from(document.querySelectorAll('.el-popper')).filter(item => {
    if (item.getAttribute('aria-hidden') !== 'false' || !item.getClientRects().length) return false;
    const style = window.getComputedStyle(item);
    return style.display !== 'none' && style.visibility !== 'hidden';
  });
  if (!candidates.length) return null;

  return candidates.reduce((closest, item) => {
    if (!closest) return item;
    const itemGap = rectangleGap(root, item.getBoundingClientRect());
    const closestGap = rectangleGap(root, closest.getBoundingClientRect());
    return itemGap < closestGap ? item : closest;
  });
}

function hoverRectangle(element: HTMLElement, popper: Element | null): HoverRectangle {
  const rects = [toRectangle(element.getBoundingClientRect())];
  if (popper?.isConnected) rects.push(toRectangle(popper.getBoundingClientRect()));
  return {
    left: Math.min(...rects.map(rect => rect.left)),
    top: Math.min(...rects.map(rect => rect.top)),
    right: Math.max(...rects.map(rect => rect.right)),
    bottom: Math.max(...rects.map(rect => rect.bottom))
  };
}

function containsPointer(rectangle: HoverRectangle, pointer: HoverPoint | null): boolean {
  if (!pointer) return false;
  return pointer.x >= rectangle.left
    && pointer.x <= rectangle.right
    && pointer.y >= rectangle.top
    && pointer.y <= rectangle.bottom;
}

function hasDismissApi(instance: ComponentPublicInstance | null): boolean {
  if (!instance) return false;
  const component = instance as ComponentPublicInstance & Record<string, unknown>;
  return ['handleClose', 'handleClickOutside', 'handleEsc', 'blur'].some(name => typeof component[name] === 'function');
}

function findComponent(element: HTMLElement, fallback: ComponentPublicInstance | null): ComponentPublicInstance | null {
  const host = element as VueHostElement;
  if (hasDismissApi(fallback)) return fallback;
  if (hasDismissApi(host.__vueParentComponent?.proxy ?? null)) return host.__vueParentComponent?.proxy ?? null;
  const nested = element.querySelector('.el-select, .el-date-editor');
  if (nested) {
    const nestedHost = nested as Element & VueHostElement;
    if (hasDismissApi(nestedHost.__vueParentComponent?.proxy ?? null)) return nestedHost.__vueParentComponent?.proxy ?? null;
  }
  return fallback;
}

function closeComponent(instance: ComponentPublicInstance | null): void {
  if (!instance) return;
  const component = instance as ComponentPublicInstance & {
    handleClose?: () => void;
    handleClickOutside?: (event?: Event) => void;
    handleEsc?: () => void;
    blur?: () => void;
  };
  if (typeof component.handleClose === 'function') component.handleClose();
  else if (typeof component.handleClickOutside === 'function') component.handleClickOutside();
  else if (typeof component.handleEsc === 'function') component.handleEsc();
  else if (typeof component.blur === 'function') component.blur();
}

function blurControlInput(element: HTMLElement): void {
  const input = element.querySelector<HTMLInputElement>('.el-date-editor input');
  input?.dispatchEvent(new FocusEvent('blur', { bubbles: true }));
}

function closeHoverControl(element: HTMLElement, fallback: ComponentPublicInstance | null): void {
  const component = findComponent(element, fallback);
  if (hasDismissApi(component)) {
    closeComponent(component);
    return;
  }
  blurControlInput(element);
}

function clearTimer(state: HoverDismissState): void {
  if (state.timer !== null) {
    window.clearTimeout(state.timer);
    state.timer = null;
  }
}

function stopMonitoring(element: HTMLElement, state: HoverDismissState): void {
  clearTimer(state);
  document.removeEventListener('pointermove', state.handleMove, true);
  states.delete(element);
}

function scheduleClose(element: HTMLElement, state: HoverDismissState): void {
  if (state.timer !== null) return;
  state.timer = window.setTimeout(() => {
    state.timer = null;
    const popper = visiblePopper(element);
    const rectangle = hoverRectangle(element, popper);
    if (containsPointer(rectangle, state.lastPointer)) return;
    stopMonitoring(element, state);
    state.close();
  }, CLOSE_DELAY_MS);
}

export const hoverDismiss: Directive<HTMLElement, (() => void) | undefined> = {
  mounted(element, binding, vnode) {
    const state: HoverDismissState = {
      timer: null,
      lastPointer: null,
      close: () => {
        if (binding.value) {
          binding.value();
          return;
        }
        closeHoverControl(element, vnode.component?.proxy ?? null);
      },
      handleEnter: () => {
        clearTimer(state);
        document.removeEventListener('pointermove', state.handleMove, true);
      },
      handleLeave: (event) => {
        state.lastPointer = { x: event.clientX, y: event.clientY };
        document.addEventListener('pointermove', state.handleMove, true);
        scheduleClose(element, state);
      },
      handleMove: (event) => {
        state.lastPointer = { x: event.clientX, y: event.clientY };
        const rectangle = hoverRectangle(element, visiblePopper(element));
        if (containsPointer(rectangle, state.lastPointer)) clearTimer(state);
        else scheduleClose(element, state);
      }
    };
    states.set(element, state);
    element.addEventListener('pointerenter', state.handleEnter);
    element.addEventListener('pointerleave', state.handleLeave);
  },
  beforeUnmount(element) {
    const state = states.get(element);
    if (!state) return;
    element.removeEventListener('pointerenter', state.handleEnter);
    element.removeEventListener('pointerleave', state.handleLeave);
    stopMonitoring(element, state);
  }
};

export default hoverDismiss;
