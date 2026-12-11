# Permission matrix

Single source of truth for who can do what on each screen. The backend seeds it into `default_permissions` (Flyway V2); every new hospital gets a copy it can adjust from the Users and permissions screen. The server checks it on every endpoint with `@PreAuthorize("@perm.can(authentication, SCREEN, ACTION)")`; the frontend only hides what the user can't open.

Actions: **VIEW** · **EDIT** (create and edit own entries) · **APPROVE** (approve, cancel, sign).

| Screen | Code | VIEW | EDIT | APPROVE |
| --- | --- | --- | --- | --- |
| الرئيسية | `HOME` | RECEPTION, OUTPATIENT, DOCTOR, NURSE, FINANCE, PHARMACY, LAB, ADMIN | — | — |
| لوحة الأسرّة | `BEDS` | RECEPTION, DOCTOR, NURSE, FINANCE, ADMIN | RECEPTION | — |
| دخول مريض | `ADT` | RECEPTION, DOCTOR, NURSE, FINANCE, LAB, PHARMACY, ADMIN | RECEPTION, DOCTOR | — |
| النقل والحجز | `TRANSFER` | RECEPTION, DOCTOR, NURSE, FINANCE, ADMIN | RECEPTION, DOCTOR | — |
| طلب دخول | `ADMISSION_REQUEST` | OUTPATIENT, DOCTOR, RECEPTION, ADMIN | OUTPATIENT, DOCTOR | — |
| مرور الطبيب | `ROUND` | DOCTOR, NURSE | DOCTOR | DOCTOR |
| الطلبات | `ORDERS` | DOCTOR, NURSE, RECEPTION, FINANCE, LAB | DOCTOR | DOCTOR |
| النتائج | `RESULTS` | DOCTOR, NURSE, LAB | LAB | LAB |
| العمليات | `OPERATIONS` | DOCTOR, NURSE, RECEPTION, FINANCE, ADMIN | DOCTOR | DOCTOR |
| وردية التمريض | `NURSING` | DOCTOR, NURSE | NURSE | — |
| تسجيل التمريض | `NURSING_ENTRY` | DOCTOR, NURSE | NURSE, RECEPTION | — |
| التغذية | `NUTRITION` | DOCTOR, NURSE, ADMIN | DOCTOR, NURSE | — |
| الصيدلية | `PHARMACY` | DOCTOR, NURSE, FINANCE, PHARMACY | PHARMACY, NURSE | PHARMACY |
| الأجهزة | `DEVICES` | DOCTOR, NURSE, FINANCE, ADMIN | DOCTOR, NURSE | ADMIN |
| حساب المريض | `ACCOUNT` | RECEPTION, FINANCE, ADMIN | FINANCE | — |
| الماليات | `PAYMENTS` | FINANCE, ADMIN | FINANCE, RECEPTION | FINANCE |
| خروج مريض | `DISCHARGE` | RECEPTION, DOCTOR, NURSE, FINANCE, PHARMACY, ADMIN | DOCTOR, RECEPTION, FINANCE | RECEPTION |
| قوائم الأسعار | `PRICE_LISTS` | FINANCE, PHARMACY, ADMIN | FINANCE | FINANCE |
| التعاقدات | `CONTRACTS` | FINANCE, RECEPTION, DOCTOR, ADMIN | FINANCE | FINANCE |
| التقارير | `REPORTS` | FINANCE, ADMIN, PHARMACY, DOCTOR, NURSE, RECEPTION, LAB | — | — |
| المستخدمين والصلاحيات | `USERS` | ADMIN | ADMIN | ADMIN |
| الاشتراك | `SUBSCRIPTION` | ADMIN | ADMIN | — |
| رفع البيانات | `DATA_IMPORT` | ADMIN | ADMIN | — |
| حالة النظام | `SYSTEM_STATUS` | ADMIN | — | — |
| تثبيت التطبيق | `INSTALL` | RECEPTION, OUTPATIENT, DOCTOR, NURSE, FINANCE, PHARMACY, LAB, ADMIN | — | — |

Departments: `RECEPTION` (الاستقبال الداخلي), `OUTPATIENT` (الاستقبال الخارجي), `DOCTOR` (الأطباء), `NURSE` (التمريض), `FINANCE` (الإدارة المالية), `PHARMACY` (الصيدلية), `LAB` (المعامل والأشعة والمناظير), `ADMIN` (الإدارة والتحكم).

`OUTPATIENT` uses the visits module (appointments and queue) and has no inpatient screens.


> `ADMISSION_REQUEST` was added in M1 (Flyway V4). The clinic or a doctor sends the request; reception sees it on the admit screen and completes it there.

> Any EDIT or APPROVE grant includes VIEW (a department can always open the screen it works on). Flyway V7 added the two VIEW grants the first seed missed: reception on PAYMENTS and NURSING_ENTRY.
