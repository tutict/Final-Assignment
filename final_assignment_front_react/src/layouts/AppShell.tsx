import { Fragment, useEffect, useState } from 'react';
import { useAuth } from '../auth/AuthContext';
import { Outlet, useLocation } from 'react-router-dom';
import Sidebar from '../components/Sidebar';
import Header from '../components/Header';
import AgentWindow from '../components/AgentWindow';
import HelpDrawer from '../components/HelpDrawer';
import Modal from '../components/Modal';

function useViewportWidth() {
  const [width, setWidth] = useState(() => window.innerWidth);
  useEffect(() => {
    const onResize = () => setWidth(window.innerWidth);
    window.addEventListener('resize', onResize);
    return () => window.removeEventListener('resize', onResize);
  }, []);
  return width;
}

export default function AppShell() {
  const { auth } = useAuth();
  const location = useLocation();
  const width = useViewportWidth();
  const mobile = width < 700;
  const desktop = width >= 1100;
  const [collapsed, setCollapsed] = useState(!desktop);
  const [navOpen, setNavOpen] = useState(false);

  useEffect(() => {
    setCollapsed(!desktop);
  }, [desktop]);

  useEffect(() => {
    if (!mobile) setNavOpen(false);
  }, [mobile]);

  useEffect(() => {
    setNavOpen(false);
  }, [location.pathname]);

  return (
    <Fragment key={auth?.sessionId ?? 'signed-out'}>
      <a className="skip-link" href="#main-content">
        跳到内容
      </a>
      <div className={`app-shell${collapsed && !mobile ? ' is-collapsed' : ''}${mobile ? ' is-mobile' : ''}`}>
        {!mobile ? <Sidebar collapsed={collapsed} mobile={false} /> : null}
        <div className="app-main">
          <Header
            showMenu={mobile || !desktop}
            navExpanded={mobile ? navOpen : !collapsed}
            onOpenNav={() => (mobile ? setNavOpen(true) : setCollapsed((value) => !value))}
          />
          <div className="app-body">
            <main id="main-content" className="app-content" tabIndex={-1}>
              <Outlet />
            </main>
            <AgentWindow />
            <HelpDrawer />
          </div>
        </div>
      </div>
      <Modal isOpen={mobile && navOpen} title="主导航" onClose={() => setNavOpen(false)} className="navigation-modal" closeOnBackdrop>
        <Sidebar collapsed={false} mobile onNavigate={() => setNavOpen(false)} />
      </Modal>
    </Fragment>
  );
}
