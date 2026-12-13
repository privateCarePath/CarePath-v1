import { render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { describe, expect, it, vi } from 'vitest';
import { RequirePermission } from './RequirePermission';

const me = { id: '1', fullName: 'ممرضة', hospitalName: 'مستشفى', department: 'NURSE', departments: ['NURSE'], permissions: { NURSING: ['VIEW'] } };
vi.mock('../auth/AuthContext', () => ({ useAuth: () => ({ me }) }));

describe('RequirePermission', () => {
  it('renders the screen when the department may view it', () => {
    render(<MemoryRouter><RequirePermission screen="NURSING"><p>جدول التمريض</p></RequirePermission></MemoryRouter>);
    expect(screen.getByText('جدول التمريض')).toBeInTheDocument();
  });

  it('shows the not-allowed page otherwise', () => {
    render(<MemoryRouter><RequirePermission screen="PAYMENTS"><p>الماليات</p></RequirePermission></MemoryRouter>);
    expect(screen.queryByText('الماليات')).not.toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('الشاشة دي مش متاحة لقسمك');
  });
});
