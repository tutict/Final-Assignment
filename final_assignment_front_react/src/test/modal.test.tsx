import { useState } from 'react';
import { describe, expect, it } from 'vitest';
import { fireEvent, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import Modal from '../components/Modal';

function ModalFlow({ backdrop = false }: { backdrop?: boolean }) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <button onClick={() => setOpen(true)}>打开车辆详情</button>
      <Modal isOpen={open} title="车辆详情" onClose={() => setOpen(false)} closeOnBackdrop={backdrop}>
        <input aria-label="备注" />
      </Modal>
    </>
  );
}

describe('modal accessibility and lifecycle', () => {
  it('names the dialog and close action for screen readers', async () => {
    render(<ModalFlow />);
    await userEvent.setup().click(screen.getByRole('button', { name: '打开车辆详情' }));
    expect(screen.getByRole('dialog', { name: '车辆详情' })).toHaveAttribute('aria-modal', 'true');
    expect(screen.getByRole('button', { name: '关闭车辆详情' })).toBeInTheDocument();
  });

  it('closes on the native Escape cancel event', async () => {
    render(<ModalFlow />);
    await userEvent.setup().click(screen.getByRole('button', { name: '打开车辆详情' }));
    fireEvent(screen.getByRole('dialog'), new Event('cancel', { cancelable: true }));
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('restores keyboard focus to the invoking control when closed', async () => {
    const user = userEvent.setup();
    render(<ModalFlow />);
    const trigger = screen.getByRole('button', { name: '打开车辆详情' });
    await user.click(trigger);
    screen.getByRole('textbox', { name: '备注' }).focus();
    await user.click(screen.getByRole('button', { name: /^(×|关闭车辆详情)$/ }));
    expect(trigger).toHaveFocus();
  });

  it('can close an opted-in drawer from its backdrop', async () => {
    render(<ModalFlow backdrop />);
    await userEvent.setup().click(screen.getByRole('button', { name: '打开车辆详情' }));
    fireEvent.click(screen.getByRole('dialog'), { clientX: 1000, clientY: 1000 });
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  it('retains form dialogs when their backdrop is clicked by default', async () => {
    render(<ModalFlow />);
    await userEvent.setup().click(screen.getByRole('button', { name: '打开车辆详情' }));
    fireEvent.click(screen.getByRole('dialog'), { clientX: 1000, clientY: 1000 });
    expect(screen.getByRole('dialog')).toBeInTheDocument();
  });

  it('cancels only the inner dialog in a nested flow', async () => {
    function NestedFlow() {
      const [outer, setOuter] = useState(false);
      const [inner, setInner] = useState(false);
      return <>
        <button onClick={() => setOuter(true)}>打开外层</button>
        <Modal isOpen={outer} title="外层表单" onClose={() => setOuter(false)}>
          <button onClick={() => setInner(true)}>打开内层</button>
          <Modal isOpen={inner} title="内层说明" onClose={() => setInner(false)}>说明</Modal>
        </Modal>
      </>;
    }
    const user = userEvent.setup();
    render(<NestedFlow />);
    await user.click(screen.getByRole('button', { name: '打开外层' }));
    await user.click(screen.getByRole('button', { name: '打开内层' }));
    fireEvent(screen.getByRole('dialog', { name: '内层说明' }), new Event('cancel', { cancelable: true }));
    expect(screen.queryByRole('dialog', { name: '内层说明' })).not.toBeInTheDocument();
    expect(screen.getByRole('dialog', { name: '外层表单' })).toBeInTheDocument();
  });
});
