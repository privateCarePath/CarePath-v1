import { act, render } from '@testing-library/react';
import { MemoryRouter, useLocation, useNavigate, type NavigateFunction } from 'react-router-dom';
import { AppRoutes } from './App';
import { I18nProvider, type Locale } from './i18n/I18n';
import { FlowProvider, type FlowState } from './state/flow';
import { PlatformSessionProvider } from './state/platformSession';
import { PortalSessionProvider } from './state/portalSession';
import { StaffSessionProvider } from './state/staffSession';

let currentPath = '';
let currentHash = '';
let currentSearch = '';
let navigate: NavigateFunction;
function LocationProbe() {
  const location = useLocation();
  navigate = useNavigate();
  currentPath = location.pathname;
  currentHash = location.hash;
  currentSearch = location.search;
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
  /** Moves as the browser does: a number for Back and Forward, or a path for an address opened in this tab. */
  const go = (to: number | string) => act(async () => (typeof to === 'number' ? navigate(to) : navigate(to)));
  return { ...result, path: () => currentPath, hash: () => currentHash, search: () => currentSearch, go };
}
