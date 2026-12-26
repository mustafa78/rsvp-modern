import React from 'react'
import ReactDOM from 'react-dom/client'
import { createBrowserRouter, Navigate, RouterProvider } from 'react-router-dom'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import App from './App'
import EventsPage from './pages/EventsPage'
import CalendarPage from './pages/CalendarPage'
import EventDetailPage from './pages/EventDetailPage'
import RsvpPage from './pages/RsvpPage'
import BulkThaaliRegistration from './pages/BulkThaaliRegistration'
import LandingPage from './pages/LandingPage'
import Login from './pages/Login'
import Register from './pages/Register'
import ForgotPassword from './pages/ForgotPassword'
import ResetPassword from './pages/ResetPassword'
import ChangePassword from './pages/ChangePassword'
import AnnouncementsPage from './pages/AnnouncementsPage'
import ProfilePage from './pages/ProfilePage'
import WebinarsPage from './pages/WebinarsPage'
import MagicJoinPage from './pages/MagicJoinPage'
// Admin pages
import AdminLayout from './pages/admin/AdminLayout'
import AdminDashboard from './pages/admin/AdminDashboard'
import EventList from './pages/admin/events/EventList'
import CreateThaaliEvent from './pages/admin/events/CreateThaaliEvent'
import CreateNiyazEvent from './pages/admin/events/CreateNiyazEvent'
import EventDetail from './pages/admin/events/EventDetail'
import DishList from './pages/admin/catalog/DishList'
import IngredientList from './pages/admin/catalog/IngredientList'
import ChefList from './pages/admin/catalog/ChefList'
import CategoryList from './pages/admin/catalog/CategoryList'
import StoreList from './pages/admin/catalog/StoreList'
import StorageLocationList from './pages/admin/catalog/StorageLocationList'
import UnitList from './pages/admin/catalog/UnitList'
import UserList from './pages/admin/settings/UserList'
import PickupZoneList from './pages/admin/settings/PickupZoneList'
import RoleManagement from './pages/admin/settings/RoleManagement'
import ThaaliOrderReport from './pages/admin/reports/ThaaliOrderReport'
import NiyazRsvpReport from './pages/admin/reports/NiyazRsvpReport'
import ShoppingListGenerator from './pages/admin/reports/ShoppingListGenerator'
import AnnouncementList from './pages/admin/announcements/AnnouncementList'
import WebinarList from './pages/admin/webinars/WebinarList'
import CreateWebinar from './pages/admin/webinars/CreateWebinar'
import WebinarAttendees from './pages/admin/webinars/WebinarAttendees'
import FamilyMembers from './pages/admin/webinars/FamilyMembers'
import WebinarReport from './pages/admin/webinars/WebinarReport'
import FmbTakhmeenList from './pages/admin/finance/FmbTakhmeenList'
import FmbTakhmeenEntry from './pages/admin/finance/FmbTakhmeenEntry'
import FmbYears from './pages/admin/finance/FmbYears'
import FmbImport from './pages/admin/finance/FmbImport'
import FmbFamilyAccount from './pages/admin/finance/FmbFamilyAccount'
import FmbContributions from './pages/admin/finance/FmbContributions'
import FmbSummary from './pages/admin/finance/FmbSummary'
import FmbReminders from './pages/admin/finance/FmbReminders'
import FmbChecks from './pages/admin/finance/FmbChecks'
import { IncomeRoute } from './pages/admin/finance/FinanceShell'
import ExpenseReview from './pages/admin/finance/expenses/ExpenseReview'
import ExpensePay from './pages/admin/finance/expenses/ExpensePay'
import ExpenseList from './pages/admin/finance/expenses/ExpenseList'
import ExpenseCategories from './pages/admin/finance/expenses/ExpenseCategories'
import MyExpenses from './pages/expenses/MyExpenses'
import AddReceipt from './pages/expenses/AddReceipt'
import TeamReceipts from './pages/expenses/TeamReceipts'
import './styles/index.css'

const router = createBrowserRouter([
  {
    path: '/',
    element: <App />,
    // optional safety net so you don't get a silent blank on errors
    errorElement: <div style={{padding:24}}>Something went wrong. <a href="/">Go home</a></div>,
    children: [
      { index: true, element: <LandingPage /> },
      { path: 'events', element: <EventsPage /> },
      { path: 'calendar', element: <CalendarPage /> },
      { path: 'events/:id', element: <EventDetailPage /> },
      { path: 'events/:id/rsvp', element: <RsvpPage /> },
      { path: 'thaali/quick-register', element: <BulkThaaliRegistration /> },
      { path: 'announcements', element: <AnnouncementsPage /> },
      { path: 'profile', element: <ProfilePage /> },
      { path: 'webinars', element: <WebinarsPage /> },
      { path: 'expenses', element: <MyExpenses /> },
      { path: 'expenses/new', element: <AddReceipt /> },
      { path: 'expenses/:id/edit', element: <AddReceipt /> },
      { path: 'expenses/team', element: <TeamReceipts /> },
      { path: 'j/:token', element: <MagicJoinPage /> },
      {
        path: 'admin',
        element: <AdminLayout />,
        children: [
          { index: true, element: <AdminDashboard /> },
          { path: 'events', element: <EventList /> },
          { path: 'events/new/thaali', element: <CreateThaaliEvent /> },
          { path: 'events/new/niyaz', element: <CreateNiyazEvent /> },
          { path: 'events/edit/thaali/:id', element: <CreateThaaliEvent /> },
          { path: 'events/edit/niyaz/:id', element: <CreateNiyazEvent /> },
          { path: 'events/:id', element: <EventDetail /> },
          { path: 'catalog/dishes', element: <DishList /> },
          { path: 'catalog/ingredients', element: <IngredientList /> },
          { path: 'catalog/chefs', element: <ChefList /> },
          { path: 'catalog/categories', element: <CategoryList /> },
          { path: 'catalog/stores', element: <StoreList /> },
          { path: 'catalog/storage-locations', element: <StorageLocationList /> },
          { path: 'catalog/units', element: <UnitList /> },
          { path: 'settings/users', element: <UserList /> },
          { path: 'settings/roles', element: <RoleManagement /> },
          { path: 'settings/zones', element: <PickupZoneList /> },
          { path: 'reports/orders/:eventId', element: <ThaaliOrderReport /> },
          { path: 'reports/rsvps/:eventId', element: <NiyazRsvpReport /> },
          { path: 'reports/shopping-list', element: <ShoppingListGenerator /> },
          { path: 'announcements', element: <AnnouncementList /> },
          { path: 'webinars', element: <WebinarList /> },
          { path: 'webinars/new', element: <CreateWebinar /> },
          { path: 'webinars/family-members', element: <FamilyMembers /> },
          { path: 'webinars/:id/attendees', element: <WebinarAttendees /> },
          { path: 'webinars/:id/report', element: <WebinarReport /> },
          { path: 'webinars/:id/edit', element: <CreateWebinar /> },
          { path: 'finance/fmb', element: <IncomeRoute><FmbTakhmeenList /></IncomeRoute> },
          { path: 'finance/fmb/entry', element: <IncomeRoute><FmbTakhmeenEntry /></IncomeRoute> },
          { path: 'finance/fmb/years', element: <IncomeRoute><FmbYears /></IncomeRoute> },
          { path: 'finance/fmb/import', element: <IncomeRoute><FmbImport /></IncomeRoute> },
          { path: 'finance/fmb/family/:personId', element: <IncomeRoute><FmbFamilyAccount /></IncomeRoute> },
          { path: 'finance/fmb/contributions', element: <IncomeRoute><FmbContributions /></IncomeRoute> },
          { path: 'finance/fmb/summary', element: <IncomeRoute><FmbSummary /></IncomeRoute> },
          { path: 'finance/fmb/reminders', element: <IncomeRoute><FmbReminders /></IncomeRoute> },
          { path: 'finance/fmb/checks', element: <IncomeRoute><FmbChecks /></IncomeRoute> },
          { path: 'finance/niyaz', element: <Navigate to="/admin/finance/niyaz/expenses" replace /> },
          { path: 'finance/niyaz/years', element: <FmbYears code="NIYAZ" /> },
          { path: 'finance/:fund/expenses', element: <ExpenseReview /> },
          { path: 'finance/:fund/expenses/pay', element: <ExpensePay /> },
          { path: 'finance/:fund/expenses/all', element: <ExpenseList /> },
          { path: 'finance/:fund/expenses/categories', element: <ExpenseCategories /> },
        ],
      },
      { path: 'login', element: <Login /> },
      { path: 'register', element: <Register /> },
      { path: 'forgot-password', element: <ForgotPassword /> },
      { path: 'reset-password', element: <ResetPassword /> },
      { path: 'change-password', element: <ChangePassword /> },
    ],
  },
])

const qc = new QueryClient()
ReactDOM.createRoot(document.getElementById('root')!).render(
  <React.StrictMode>
    <QueryClientProvider client={qc}>
      <RouterProvider router={router} />
    </QueryClientProvider>
  </React.StrictMode>
)