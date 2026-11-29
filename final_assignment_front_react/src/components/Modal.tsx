import clsx from 'clsx';
import { useEffect, useId, useRef } from 'react';
import { createPortal } from 'react-dom';
import { FiX } from 'react-icons/fi';

interface ModalProps {
  isOpen: boolean;
  title: string;
  onClose: () => void;
  children?: React.ReactNode;
  footerActions?: React.ReactNode;
  wide?: boolean;
  className?: string;
  closeOnBackdrop?: boolean;
}

export default function Modal({
  isOpen,
  title,
  onClose,
  children,
  footerActions,
  wide,
  className,
  closeOnBackdrop = false,
}: ModalProps) {
  const dialogRef = useRef<HTMLDialogElement>(null);
  const titleId = useId();

  useEffect(() => {
    if (!isOpen || !dialogRef.current) return;
    const dialog = dialogRef.current;
    const trigger = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    dialog.showModal();
    return () => {
      dialog.close();
      if (trigger?.isConnected) trigger.focus({ preventScroll: true });
    };
  }, [isOpen]);

  if (!isOpen) return null;
  return createPortal(
      <dialog
        ref={dialogRef}
        className={clsx('modal', wide && 'modal-wide', className)}
        aria-modal="true"
        aria-labelledby={titleId}
        onCancel={(event) => {
          event.preventDefault();
          event.stopPropagation();
          onClose();
        }}
        onClick={(event) => {
          if (!closeOnBackdrop || event.target !== event.currentTarget) return;
          const rect = event.currentTarget.getBoundingClientRect();
          if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) onClose();
        }}
        onKeyDown={(event) => {
          // Escape belongs to the top modal, not a background drawer/listener.
          if (event.key === 'Escape') event.stopPropagation();
        }}
      >
        <div className="modal-header">
          <h3 id={titleId}>{title}</h3>
          <button type="button" className="icon-button" onClick={onClose} aria-label={`关闭${title}`}>
            <FiX aria-hidden="true" />
          </button>
        </div>
        <div className="modal-body">{children}</div>
        {footerActions ? <div className="modal-footer">{footerActions}</div> : null}
      </dialog>,
    document.body
  );
}
