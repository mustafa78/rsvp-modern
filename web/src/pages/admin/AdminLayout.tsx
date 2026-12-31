import { useEffect, useState, useMemo } from 'react';
import { Link, Outlet, useLocation } from 'react-router-dom';
import { useQuery } from '@tanstack/react-query';
import { api } from '../../api/client';
import { isFinanceOnly, useChecksDue, useExpenseCounts } from '../../lib/finance';

type NavItem = {
  label: string;
  path?: string;
  children?: { label: string; path: string; disabled?: boolean; badge?: number }[];
};

/** A count beside a menu item, for things waiting to be done. */
function MenuBadge({ count }: { count: number }) {
  if (count <= 0) return null;
  return (
    <span className="ml-2 inline-flex min-w-[1.25rem] items-center justify-center rounded-full bg-amber-400 px-1.5 text-[11px] font-semibold leading-5 tabular-nums text-gray-900">
      {count > 99 ? '99+' : count}
    </span>
  );
}

type User = {
  personId: number;
  roles: string[];
};

// Helper to check if user has a specific role
const hasRole = (roles: string[], role: string) => roles?.includes(role) ?? false;
// A Super Admin can do everything an Admin can.
const isAdmin = (roles: string[]) => hasRole(roles, 'ADMIN') || hasRole(roles, 'SUPER_ADMIN');
const isNiyazCoordinator = (roles: string[]) => hasRole(roles, 'NIYAZ_COORDINATOR');
const isThaaliCoordinator = (roles: string[]) => hasRole(roles, 'THAALI_COORDINATOR');
const isMenuCoordinator = (roles: string[]) => hasRole(roles, 'MENU_COORDINATOR');
const isShoppingCoordinator = (roles: string[]) => hasRole(roles, 'SHOPPING_COORDINATOR');
const isDanaCoordinator = (roles: string[]) => hasRole(roles, 'DANA_COORDINATOR');
const isWebinarCoordinator = (roles: string[]) => hasRole(roles, 'WEBINAR_COORDINATOR');

/**
 * Which finance sections a person sees. Finance is for the Super Admin and the funds' own roles,
 * never a plain Admin. Janab (FMB_TAKHMEEN) also looks at Niyaz expenses.
 */
function financeAccess(roles: string[]) {
  const superAdmin = hasRole(roles, 'SUPER_ADMIN');
  const fmbIncome = superAdmin || hasRole(roles, 'FMB_TAKHMEEN') || hasRole(roles, 'FMB_TREASURER');
  return {
    fmbIncome,
    fmb: fmbIncome || hasRole(roles, 'FMB_SECRETARY'),
    niyaz: superAdmin || hasRole(roles, 'FMB_TAKHMEEN') || hasRole(roles, 'NIYAZ_TREASURER') || hasRole(roles, 'NIYAZ_SECRETARY'),
    // The count badges are for the people who act on them: the treasurers and the Super Admin.
    fmbReview: superAdmin || hasRole(roles, 'FMB_TREASURER'),
    niyazReview: superAdmin || hasRole(roles, 'NIYAZ_TREASURER'),
  };
}

// Build navigation items based on user roles
type Waiting = { checksDue: number; fmbExpenses: number; niyazExpenses: number };

const getNavItems = (roles: string[], waiting: Waiting = { checksDue: 0, fmbExpenses: 0, niyazExpenses: 0 }): NavItem[] => {
  const items: NavItem[] = [];
  const admin = isAdmin(roles);
  const niyazCoord = isNiyazCoordinator(roles);
  const thaaliCoord = isThaaliCoordinator(roles);
  const danaCoord = isDanaCoordinator(roles);

  // Finance figures are for the Super Admin and the department's own finance roles. Never plain Admin.
  const superAdmin = hasRole(roles, 'SUPER_ADMIN');
  const access = financeAccess(roles);
  // Someone who holds only finance roles has nothing on the dashboard.
  const financeOnly = isFinanceOnly(roles);

  // Dashboard - visible to all other admin panel users
  if (!financeOnly) {
    items.push({ label: 'Dashboard', path: '/admin' });
  }

  // Events section
  const eventChildren: { label: string; path: string }[] = [];
  const shoppingCoord = isShoppingCoordinator(roles);
  if (admin || niyazCoord || thaaliCoord || danaCoord || shoppingCoord) {
    eventChildren.push({ label: 'All Events', path: '/admin/events' });
  }
  if (admin || thaaliCoord) {
    eventChildren.push({ label: 'Create Thaali', path: '/admin/events/new/thaali' });
  }
  if (admin || niyazCoord) {
    eventChildren.push({ label: 'Create Niyaz', path: '/admin/events/new/niyaz' });
  }
  if (eventChildren.length > 0) {
    items.push({ label: 'Events', children: eventChildren });
  }

  // Catalog - based on role
  const menuCoord = isMenuCoordinator(roles);

  if (admin || menuCoord || shoppingCoord) {
    const catalogChildren: { label: string; path: string }[] = [];

    // Dishes - Admin, Menu Coordinator, Shopping Coordinator (view only for Shopping)
    if (admin || menuCoord || shoppingCoord) {
      catalogChildren.push({ label: 'Dishes', path: '/admin/catalog/dishes' });
    }
    // Ingredients - Admin, Menu Coordinator, Shopping Coordinator
    if (admin || menuCoord || shoppingCoord) {
      catalogChildren.push({ label: 'Ingredients', path: '/admin/catalog/ingredients' });
    }
    // Chefs - Admin, Menu Coordinator
    if (admin || menuCoord) {
      catalogChildren.push({ label: 'Chefs', path: '/admin/catalog/chefs' });
    }
    // Categories - Admin, Menu Coordinator, Shopping Coordinator
    if (admin || menuCoord || shoppingCoord) {
      catalogChildren.push({ label: 'Ingredient categories', path: '/admin/catalog/categories' });
    }
    // Stores - Admin, Shopping Coordinator
    if (admin || shoppingCoord) {
      catalogChildren.push({ label: 'Stores', path: '/admin/catalog/stores' });
    }
    // Storage Locations - Admin, Shopping Coordinator
    if (admin || shoppingCoord) {
      catalogChildren.push({ label: 'Storage Locations', path: '/admin/catalog/storage-locations' });
    }
    // Units - Admin, Menu Coordinator, Shopping Coordinator
    if (admin || menuCoord || shoppingCoord) {
      catalogChildren.push({ label: 'Units', path: '/admin/catalog/units' });
    }

    if (catalogChildren.length > 0) {
      items.push({ label: 'Catalog', children: catalogChildren });
    }
  }

  // Reports - Admin, Shopping Coordinator, and Dana Coordinator
  if (admin || shoppingCoord || danaCoord) {
    items.push({
      label: 'Reports',
      children: [
        { label: 'Shopping List Generator', path: '/admin/reports/shopping-list' },
      ],
    });
  }

  // Announcements - admin and coordinators
  if (admin || niyazCoord || thaaliCoord) {
    items.push({ label: 'Announcements', path: '/admin/announcements' });
  }

  // Meetings (webinars in the code) - admin and webinar coordinators
  if (admin || isWebinarCoordinator(roles)) {
    items.push({
      label: 'Meetings',
      children: [
        { label: 'All Meetings', path: '/admin/webinars' },
        { label: 'New Meeting', path: '/admin/webinars/new' },
        { label: 'Family Members', path: '/admin/webinars/family-members' },
      ],
    });
  }

  // One menu section per fund.
  if (access.fmb) {
    const financeChildren: NonNullable<NavItem['children']> = [];
    if (access.fmbIncome) {
      financeChildren.push({ label: 'Takhmeen list', path: '/admin/finance/fmb' });
      if (superAdmin || hasRole(roles, 'FMB_TAKHMEEN')) {
        financeChildren.push({ label: 'Takhmeen Form', path: '/admin/finance/fmb/entry' });
      }
      financeChildren.push({ label: 'Post-dated checks', path: '/admin/finance/fmb/checks', badge: waiting.checksDue });
    }
    financeChildren.push({ label: 'Expenses', path: '/admin/finance/fmb/expenses', badge: waiting.fmbExpenses });
    items.push({ label: 'FMB Finance', children: financeChildren });
  }
  if (access.niyaz) {
    const niyazChildren: NonNullable<NavItem['children']> = [
      { label: 'Expenses', path: '/admin/finance/niyaz/expenses', badge: waiting.niyazExpenses },
    ];
    if (superAdmin) niyazChildren.push({ label: 'Years', path: '/admin/finance/niyaz/years' });
    items.push({ label: 'Niyaz Finance', children: niyazChildren });
  }

  // Settings - admin only
  if (admin) {
    items.push({
      label: 'Settings',
      children: [
        { label: 'Users', path: '/admin/settings/users' },
        { label: 'Roles', path: '/admin/settings/roles' },
        { label: 'Pickup Zones', path: '/admin/settings/zones' },
      ],
    });
  }

  return items;
};

function ChevronDown({ open }: { open: boolean }) {
  return (
    <svg
      className={`w-4 h-4 transition-transform ${open ? 'rotate-180' : ''}`}
      fill="none"
      stroke="currentColor"
      viewBox="0 0 24 24"
    >
      <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M19 9l-7 7-7-7" />
    </svg>
  );
}

function NavSection({ item }: { item: NavItem }) {
  const location = useLocation();
  const [open, setOpen] = useState(() => {
    if (!item.children) return false;
    return item.children.some((c) => location.pathname === c.path);
  });

  const isActive = (path: string) => location.pathname === path;

  if (item.path && !item.children) {
    return (
      <Link
        to={item.path}
        className={`block px-4 py-2 rounded-lg mx-2 transition-colors ${
          isActive(item.path)
            ? 'bg-purple-600/30 text-white border-l-2 border-purple-400'
            : 'text-gray-300 hover:bg-white/5 hover:text-white'
        }`}
      >
        {item.label}
      </Link>
    );
  }

  return (
    <div>
      <button
        onClick={() => setOpen(!open)}
        className="w-full flex items-center justify-between px-4 py-2 mx-2 text-gray-300 hover:bg-white/5 hover:text-white rounded-lg transition-colors"
        style={{ width: 'calc(100% - 1rem)' }}
      >
        <span className="flex items-center">
          {item.label}
          {!open && <MenuBadge count={(item.children ?? []).reduce((sum, c) => sum + (c.badge ?? 0), 0)} />}
        </span>
        <ChevronDown open={open} />
      </button>
      {open && item.children && (
        <div className="ml-4 mt-1 space-y-1">
          {item.children.map((child) => (
            <Link
              key={child.path}
              to={child.path}
              className={`block px-4 py-1.5 rounded-lg mx-2 text-sm transition-colors ${
                child.disabled
                  ? 'text-gray-500 cursor-not-allowed'
                  : isActive(child.path)
                  ? 'bg-purple-600/30 text-white border-l-2 border-purple-400'
                  : 'text-gray-400 hover:bg-white/5 hover:text-white'
              }`}
              onClick={(e) => child.disabled && e.preventDefault()}
            >
              {child.label}
              <MenuBadge count={child.badge ?? 0} />
            </Link>
          ))}
        </div>
      )}
    </div>
  );
}

export default function AdminLayout() {
  const { data: user } = useQuery<User>({
    queryKey: ['me'],
    queryFn: () => api.me() as Promise<User>,
    staleTime: 1000 * 60 * 5,
  });

  // Things waiting in finance: post-dated checks whose date has come, for those who see FMB
  // income; receipts to review and people to pay, for those who review a fund's expenses.
  const access = financeAccess(user?.roles || []);
  const checksDue = useChecksDue(access.fmbIncome)?.count ?? 0;
  const fmbCounts = useExpenseCounts('FMB', access.fmbReview);
  const niyazCounts = useExpenseCounts('NIYAZ', access.niyazReview);
  // The expense screens read the same counts for everyone who opens them, so ask the cache only for reviewers.
  const fmbExpenses = access.fmbReview ? (fmbCounts?.toReview ?? 0) + (fmbCounts?.toPay ?? 0) : 0;
  const niyazExpenses = access.niyazReview ? (niyazCounts?.toReview ?? 0) + (niyazCounts?.toPay ?? 0) : 0;

  const navItems = useMemo(() => {
    return getNavItems(user?.roles || [], { checksDue, fmbExpenses, niyazExpenses });
  }, [user?.roles, checksDue, fmbExpenses, niyazExpenses]);

  // On phones the menu is a drawer opened from the bar below; from md up it is always shown.
  const location = useLocation();
  const [menuOpen, setMenuOpen] = useState(false);
  useEffect(() => { setMenuOpen(false); }, [location.pathname]);
  useEffect(() => {
    if (!menuOpen) return;
    const onKey = (e: KeyboardEvent) => { if (e.key === 'Escape') setMenuOpen(false); };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [menuOpen]);

  return (
    <div className="md:flex min-h-[calc(100vh-7rem)]">
      {/* Phone-only bar with the menu button */}
      <div className="md:hidden sticky top-16 z-30 flex items-center gap-3 bg-gray-900 px-4 py-2 text-white">
        <button
          type="button"
          onClick={() => setMenuOpen((o) => !o)}
          aria-expanded={menuOpen}
          aria-controls="admin-menu"
          className="inline-flex items-center gap-2 rounded-lg px-2 py-1.5 text-sm font-medium hover:bg-white/10 focus-visible:outline focus-visible:outline-2 focus-visible:outline-purple-300"
        >
          <svg className="h-5 w-5" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" aria-hidden="true">
            {menuOpen ? <path d="M6 6l12 12M18 6L6 18" /> : <path d="M4 7h16M4 12h16M4 17h16" />}
          </svg>
          {menuOpen ? 'Close menu' : 'Admin menu'}
        </button>
      </div>
      {menuOpen && (
        <div className="md:hidden fixed inset-0 top-16 z-30 bg-black/40" onClick={() => setMenuOpen(false)} aria-hidden="true" />
      )}

      {/* Sidebar */}
      <aside
        id="admin-menu"
        className={`fixed bottom-0 left-0 top-16 z-40 w-64 max-w-[85vw] overflow-y-auto transition-[transform,visibility] duration-200 md:static md:z-auto md:w-56 md:max-w-none md:translate-x-0 md:visible md:overflow-visible lg:w-64 bg-gradient-to-b from-gray-900 via-gray-900 to-purple-900 text-white flex-shrink-0 ${
          menuOpen ? 'translate-x-0 visible' : '-translate-x-full invisible'
        }`}
      >
        <div className="p-4 border-b border-white/10">
          <div className="flex items-center gap-2">
            <div className="w-8 h-8 rounded-lg bg-white/10 flex items-center justify-center">
              <svg className="w-5 h-5 text-purple-300" fill="none" stroke="currentColor" viewBox="0 0 24 24">
                <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M10.325 4.317c.426-1.756 2.924-1.756 3.35 0a1.724 1.724 0 002.573 1.066c1.543-.94 3.31.826 2.37 2.37a1.724 1.724 0 001.065 2.572c1.756.426 1.756 2.924 0 3.35a1.724 1.724 0 00-1.066 2.573c.94 1.543-.826 3.31-2.37 2.37a1.724 1.724 0 00-2.572 1.065c-.426 1.756-2.924 1.756-3.35 0a1.724 1.724 0 00-2.573-1.066c-1.543.94-3.31-.826-2.37-2.37a1.724 1.724 0 00-1.065-2.572c-1.756-.426-1.756-2.924 0-3.35a1.724 1.724 0 001.066-2.573c-.94-1.543.826-3.31 2.37-2.37.996.608 2.296.07 2.572-1.065z" />
                <path strokeLinecap="round" strokeLinejoin="round" strokeWidth={2} d="M15 12a3 3 0 11-6 0 3 3 0 016 0z" />
              </svg>
            </div>
            <h2 className="text-lg font-semibold">Admin Panel</h2>
          </div>
        </div>
        <nav className="py-4 space-y-1">
          {navItems.map((item) => (
            <NavSection key={item.label} item={item} />
          ))}
        </nav>
      </aside>

      {/* Main Content */}
      <main className="flex-1 min-w-0 bg-gray-50 p-4 lg:p-8 overflow-x-auto">
        <div className="max-w-[1600px]">
          <Outlet />
        </div>
      </main>
    </div>
  );
}
