import { useEffect, useState } from 'react';
import { searchFacilities, type FacilitySearchResult } from '../../api/staff';
import { Field } from '../../components/auth';
import { useI18n } from '../../i18n/I18n';

const SEARCH_DEBOUNCE_MS = 220;

/**
 * Finds the clinic by name, then shows the one picked. A staff account is a role at a named clinic, so the
 * sign-in page and the forgotten-password page both start here. `onChange(null)` also says that someone types.
 */
export function ClinicPicker({ facility, onChange, disabled }: {
  facility: FacilitySearchResult | null;
  onChange: (facility: FacilitySearchResult | null) => void;
  disabled?: boolean;
}) {
  const { t } = useI18n();
  const [query, setQuery] = useState('');
  const [results, setResults] = useState<FacilitySearchResult[]>([]);
  const [searching, setSearching] = useState(false);
  const [searchFailed, setSearchFailed] = useState(false);
  const [focusSearch, setFocusSearch] = useState(false);

  useEffect(() => {
    const term = query.trim();
    if (!term || facility) {
      setResults([]);
      setSearching(false);
      setSearchFailed(false);
      return;
    }
    setSearching(true);
    let current = true;
    const timer = setTimeout(() => {
      searchFacilities(term)
        .then((hits) => {
          if (!current) return;
          setResults(hits);
          setSearchFailed(false);
        })
        .catch(() => {
          if (!current) return;
          setResults([]);
          setSearchFailed(true);
        })
        .finally(() => {
          if (current) setSearching(false);
        });
    }, SEARCH_DEBOUNCE_MS);
    return () => {
      current = false;
      clearTimeout(timer);
    };
  }, [query, facility]);

  function change() {
    setFocusSearch(true);
    setQuery('');
    onChange(null);
  }

  return facility ? (
    <div className="auth-field">
      <div className="auth-field__head">
        <span>{t('staff.login.facilityLabel')}</span>
        <button type="button" className="auth-linkbtn" onClick={change} disabled={disabled}>
          {t('staff.login.change')}
        </button>
      </div>
      <div className="card auth-facility auth-facility--picked">
        <span className="auth-facility__name">{facility.name}</span>
        {facility.address && <span className="auth-facility__meta">{facility.address}</span>}
        {facility.verification_status === 'PENDING' && (
          <span className="tag tag-accent auth-facility__tag">{t('staff.login.pendingTag')}</span>
        )}
      </div>
    </div>
  ) : (
    <>
      <Field
        label={t('staff.login.facilityLabel')}
        help={query.trim() ? undefined : t('staff.login.chooseFacility')}
        live={
          query.trim() ? (
            searching ? (
              <div className="auth-help">{t('staff.login.searching')}</div>
            ) : searchFailed ? (
              <div className="auth-help auth-help--error">{t('staff.login.searchFailed')}</div>
            ) : results.length === 0 ? (
              <div className="auth-help">{t('staff.login.noMatch')}</div>
            ) : undefined
          ) : undefined
        }
        input={{
          name: 'facility',
          value: query,
          onChange: (e) => {
            setQuery(e.target.value);
            onChange(null);
          },
          placeholder: t('staff.login.facilityPlaceholder'),
          autoComplete: 'off',
          dir: 'auto',
          // Only after "Change", so a fresh page does not jump the focus.
          autoFocus: focusSearch,
        }}
      />
      {!searching && results.length > 0 && (
        <div className="auth-facilities">
          {results.map((f) => (
            <button key={f.id} type="button" className="card auth-facility" onClick={() => onChange(f)}>
              <span className="auth-facility__name">{f.name}</span>
              {f.address && <span className="auth-facility__meta">{f.address}</span>}
              {f.verification_status === 'PENDING' && (
                <span className="tag tag-accent auth-facility__tag">{t('staff.login.pendingTag')}</span>
              )}
            </button>
          ))}
        </div>
      )}
    </>
  );
}
