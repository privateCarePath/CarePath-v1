import { render } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { AppRoutes } from './App';
import { I18nProvider, type Locale } from './i18n/I18n';
import { FlowProvider, type FlowState } from './state/flow';

let currentPath = '';
function LocationProbe() {
  currentPath = useLocation().pathname;
  return null;
}

export function renderAt(path: string, options: { flow?: FlowState; locale?: Locale } = {}) {
  const result = render(
    <I18nProvider initialLocale={options.locale ?? 'ar'}>
      <FlowProvider initial={options.flow}>
        <MemoryRouter initialEntries={[path]} future={{ v7_startTransition: true, v7_relativeSplatPath: true }}>
          <AppRoutes />
          <LocationProbe />
        </MemoryRouter>
      </FlowProvider>
    </I18nProvider>,
  );
  return { ...result, path: () => currentPath };
}
