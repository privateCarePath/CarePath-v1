import { useSearchParams } from 'react-router-dom';
import { AccountPicker } from '../components/billing/AccountPicker';
import { AccountView } from '../components/billing/AccountView';

export function AccountsPage() {
  const [params, setParams] = useSearchParams();
  const id = params.get('admission');
  return (
    <section className="cp-page">
      <div className="cp-page-head">
        <h1 className="cp-h1">حساب المريض</h1>
        {id && <button type="button" className="cp-link" onClick={() => setParams({})}>كل الحسابات</button>}
      </div>
      {id ? <AccountView admissionId={id} /> : <AccountPicker onSelect={(r) => setParams({ admission: r.admissionId })} />}
    </section>
  );
}
