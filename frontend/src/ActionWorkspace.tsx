import { createContext, useContext, useEffect } from 'react';
import { createPortal } from 'react-dom';
import type { ReactNode } from 'react';

export const ActionWorkspace = createContext<{
  target: HTMLDivElement | null;
  answerRef?: { current: ((text: string, correction: boolean) => Promise<string>) | undefined };
  open: (cancel: () => void) => void;
  close: () => void;
}>({ target: null, open: () => {}, close: () => {} });

export function ActionForm({ children, cancel }: { children: ReactNode; cancel: () => void }) {
  const { target, open, close } = useContext(ActionWorkspace);
  useEffect(() => {
    open(cancel);
    return close;
  }, [open, close]);
  return target ? createPortal(children, target) : null;
}
