import { render } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { AppRoutes } from './App';
import { I18nProvider, type Locale } from './i18n/I18n';
import { FlowProvider, type FlowState } from './state/flow';
import { PlatformSessionProvider } from './state/platformSession';
import { PortalSessionProvider } from './state/portalSession';
import { StaffSessionProvider } from './state/staffSession';

let currentPath = '';
let currentHash = '';
function LocationProbe() {
  const location = useLocation();
  currentPath = location.pathname;
  currentHash = location.hash;
  return null;
}

/**
 * `live` renders the routes of a VITE_API_MODE=live build; the default is the mock build the
 * tests run as.
 */
export function renderAt(path: string, options: { flow?: FlowState; locale?: Locale; live?: boolean } = {}) {
  const result = render(
    <I18nProvider initialLocale={options.locale ?? 'ar'}>
      <FlowProvider initial={options.flow}>
        <StaffSessionProvider>
          <PlatformSessionProvider>
            <PortalSessionProvider>
              <MemoryRouter initialEntries={[path]}>
                <AppRoutes live={options.live} />
                <LocationProbe />
              </MemoryRouter>
            </PortalSessionProvider>
          </PlatformSessionProvider>
        </StaffSessionProvider>
      </FlowProvider>
    </I18nProvider>,
  );
  return { ...result, path: () => currentPath, hash: () => currentHash };
}
