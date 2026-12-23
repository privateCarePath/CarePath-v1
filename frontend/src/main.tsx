import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import { App } from './App';
import { I18nProvider } from './i18n/I18n';
import { FlowProvider } from './state/flow';
import { PlatformSessionProvider } from './state/platformSession';
import { PortalSessionProvider } from './state/portalSession';
import { StaffSessionProvider } from './state/staffSession';
import './styles/fonts';
import './styles/broadsheet.css';
import './styles/auth.css';
import './styles/admin.css';

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <I18nProvider>
      <FlowProvider>
        <StaffSessionProvider>
          <PlatformSessionProvider>
            <PortalSessionProvider>
              <BrowserRouter>
                <App />
              </BrowserRouter>
            </PortalSessionProvider>
          </PlatformSessionProvider>
        </StaffSessionProvider>
      </FlowProvider>
    </I18nProvider>
  </StrictMode>,
);
