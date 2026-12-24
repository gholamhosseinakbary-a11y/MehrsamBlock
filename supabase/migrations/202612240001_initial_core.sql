-- Mehrsam Block: multi-tenant accounting and factory core (Supabase/PostgreSQL)
create extension if not exists pgcrypto;
create type public.app_role as enum ('owner','accountant','warehouse','sales','production');
create type public.document_status as enum ('draft','posted','reversed');
create type public.document_kind as enum ('sale','purchase','production','receipt','payment','payroll','cash_transfer','journal');

create table public.organizations (
  id uuid primary key default gen_random_uuid(), name text not null,
  currency_code text not null default 'IRR', created_at timestamptz not null default now()
);
create table public.memberships (
  organization_id uuid not null references public.organizations(id) on delete cascade,
  user_id uuid not null references auth.users(id) on delete cascade,
  role public.app_role not null default 'sales', active boolean not null default true,
  created_at timestamptz not null default now(), primary key (organization_id,user_id)
);
create table public.parties (
  id uuid primary key default gen_random_uuid(), organization_id uuid not null references public.organizations(id),
  party_type text not null check (party_type in ('customer','supplier','both','employee')),
  code text, name text not null, phone text, address text, created_at timestamptz not null default now(),
  unique (organization_id,code)
);
create table public.accounts (
  id uuid primary key default gen_random_uuid(), organization_id uuid not null references public.organizations(id),
  code text not null, name text not null, account_type text not null check (account_type in ('asset','liability','equity','revenue','expense','cost')),
  parent_id uuid references public.accounts(id), active boolean not null default true,
  unique (organization_id,code)
);
create table public.products (
  id uuid primary key default gen_random_uuid(), organization_id uuid not null references public.organizations(id),
  code text not null, name text not null, length_mm integer, width_mm integer, height_mm integer,
  weight_kg numeric(14,3), unit text not null default 'عدد', active boolean not null default true,
  unique (organization_id,code)
);
create table public.materials (
  id uuid primary key default gen_random_uuid(), organization_id uuid not null references public.organizations(id),
  code text not null, name text not null, unit text not null, active boolean not null default true,
  unique (organization_id,code)
);
create table public.recipes (
  id uuid primary key default gen_random_uuid(), organization_id uuid not null references public.organizations(id),
  product_id uuid not null references public.products(id), material_id uuid not null references public.materials(id),
  quantity_per_unit numeric(18,6) not null check(quantity_per_unit >= 0), waste_percent numeric(8,4) not null default 0 check(waste_percent between 0 and 100),
  unique(product_id,material_id)
);
create table public.documents (
  id uuid primary key default gen_random_uuid(), organization_id uuid not null references public.organizations(id),
  document_no bigint, kind public.document_kind not null, status public.document_status not null default 'draft',
  party_id uuid references public.parties(id), document_date date not null default current_date,
  due_date date, subtotal numeric(20,2) not null default 0, discount numeric(20,2) not null default 0,
  tax numeric(20,2) not null default 0, total numeric(20,2) not null default 0,
  notes text, created_by uuid references auth.users(id), device_id uuid, client_request_id uuid not null,
  reverses_document_id uuid references public.documents(id), created_at timestamptz not null default now(),
  posted_at timestamptz, unique(organization_id,document_no), unique(organization_id,client_request_id)
);
create table public.document_lines (
  id uuid primary key default gen_random_uuid(), document_id uuid not null references public.documents(id) on delete cascade,
  product_id uuid references public.products(id), material_id uuid references public.materials(id),
  description text not null, quantity numeric(18,4) not null check(quantity >= 0), unit_price numeric(20,2) not null default 0,
  line_total numeric(20,2) not null default 0
);
create table public.journal_entries (
  id uuid primary key default gen_random_uuid(), organization_id uuid not null references public.organizations(id),
  document_id uuid not null references public.documents(id), account_id uuid not null references public.accounts(id),
  party_id uuid references public.parties(id), debit numeric(20,2) not null default 0 check(debit >= 0),
  credit numeric(20,2) not null default 0 check(credit >= 0), entry_date date not null default current_date,
  check ((debit = 0) <> (credit = 0))
);
create table public.audit_log (
  id bigint generated always as identity primary key, organization_id uuid not null references public.organizations(id),
  actor_id uuid references auth.users(id), device_id uuid, entity_table text not null, entity_id uuid,
  operation text not null, before_data jsonb, after_data jsonb, occurred_at timestamptz not null default now()
);
create table public.sync_queue (
  id uuid primary key default gen_random_uuid(), organization_id uuid not null references public.organizations(id),
  user_id uuid not null references auth.users(id), device_id uuid not null, request_id uuid not null,
  payload jsonb not null, state text not null default 'pending' check(state in ('pending','processed','conflict','failed')),
  server_result jsonb, created_at timestamptz not null default now(), processed_at timestamptz,
  unique(organization_id,request_id)
);

create or replace function public.is_org_member(org uuid) returns boolean language sql stable security definer set search_path=public as $$
 select exists(select 1 from public.memberships m where m.organization_id=org and m.user_id=auth.uid() and m.active)
$$;
create or replace function public.has_org_role(org uuid, allowed public.app_role[]) returns boolean language sql stable security definer set search_path=public as $$
 select exists(select 1 from public.memberships m where m.organization_id=org and m.user_id=auth.uid() and m.active and m.role=any(allowed))
$$;

alter table public.organizations enable row level security;
alter table public.memberships enable row level security;
alter table public.parties enable row level security;
alter table public.accounts enable row level security;
alter table public.products enable row level security;
alter table public.materials enable row level security;
alter table public.recipes enable row level security;
alter table public.documents enable row level security;
alter table public.document_lines enable row level security;
alter table public.journal_entries enable row level security;
alter table public.audit_log enable row level security;
alter table public.sync_queue enable row level security;

create policy org_read on public.organizations for select using(public.is_org_member(id));
create policy memberships_read on public.memberships for select using(public.is_org_member(organization_id));
create policy memberships_owner_manage on public.memberships for all using(public.has_org_role(organization_id,array['owner']::public.app_role[])) with check(public.has_org_role(organization_id,array['owner']::public.app_role[]));
-- Tenant isolation. Role-specific write policies are deliberately conservative; extend per screen/action before production rollout.
do $$ declare t text; begin
 foreach t in array array['parties','accounts','products','materials','recipes','documents','document_lines','journal_entries','audit_log','sync_queue'] loop
  execute format('create policy tenant_select on public.%I for select using(public.is_org_member(organization_id))',t);
  execute format('create policy tenant_insert on public.%I for insert with check(public.is_org_member(organization_id))',t);
 end loop;
end $$;
-- Posted documents are immutable: corrections must be recorded as reversal documents.
create or replace function public.prevent_posted_document_mutation() returns trigger language plpgsql as $$
begin
 if old.status in ('posted','reversed') then raise exception 'Posted documents are immutable; create a reversal/correction document.'; end if;
 return new;
end $$;
create trigger immutable_posted_documents before update or delete on public.documents for each row execute function public.prevent_posted_document_mutation();
-- Journal balance is validated when posting by the server-side posting workflow; never expose direct posting to clients.
