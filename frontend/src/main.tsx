import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { BrowserRouter } from 'react-router-dom';
import { App } from './App';
import { I18nProvider } from './i18n/I18n';
import { FlowProvider } from './state/flow';
import './styles/fonts';
import './styles/broadsheet.css';
import './styles/auth.css';

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <I18nProvider>
      <FlowProvider>
        <BrowserRouter future={{ v7_startTransition: true, v7_relativeSplatPath: true }}>
          <App />
        </BrowserRouter>
      </FlowProvider>
    </I18nProvider>
  </StrictMode>,
);
