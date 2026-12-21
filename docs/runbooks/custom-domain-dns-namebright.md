# Custom domains: domain verification and DNS at NameBright

This guide covers the manual, browser-only steps that attach `comply.joelhess.com` and
`api.comply.joelhess.com` to the Comply dev platform:

1. Verify `joelhess.com` in Google Search Console.
2. Add two CNAME records at NameBright.
3. Check the records from a terminal.

It expands steps 1 and 2 of [operations.md, "Custom domains" → "First setup"](operations.md#custom-domains). That
section owns the rest of the rollout: Identity Platform, the comply-web image, apply A, the certificate wait, apply B
and the checks. The design is in ADR-016 (`docs/adr/ADR-016-custom-domains.md`).

Nothing here changes GCP or Terraform, and the existing `run.app` URLs keep working throughout.

| Hostname | Serves | DNS record |
|---|---|---|
| `comply.joelhess.com` | comply-web (landing page and workbench) | `CNAME` → `ghs.googlehosted.com` |
| `api.comply.joelhess.com` | comply-api | `CNAME` → `ghs.googlehosted.com` |

## 0. Before you start

### Confirm that you own the domain

```bash
whois joelhess.com | grep -iE 'Registrant (Name|Organization)|Registrar:|Creation Date'
```

The registrant must be you or a privacy service acting for you (here `NameBrightPrivacy.com`). If it names a domain
reseller such as HugeDomains, or the site redirects to a "for sale" page, you do not own the domain, and nothing below
will work. This check exists because the first candidate, `investcross.com`, turned out to be held by HugeDomains.

### Confirm that NameBright hosts the DNS

```bash
dig +short NS joelhess.com
```

Expected:

```
ns1.namebrightdns.com.
ns2.namebrightdns.com.
```

If it prints Cloudflare nameservers (`*.ns.cloudflare.com`) instead, stop. The records would then have to go in
Cloudflare, and this guide does not apply. As of 2026-12-21, `joelhess.com` (registered that day through NameBright)
uses NameBright DNS.

### Find the Google account that runs Terraform

The domain must be verified by the same Google account that runs `terraform apply`. Otherwise, Google refuses to create
the domain mappings.

```bash
gcloud config get-value account
```

Use the account this prints for Search Console in step 1.

## 1. Verify the domain in Google Search Console

1. Open **https://search.google.com/search-console**, signed in as the account above.
2. Open the property menu (top left), then **Add property**.
3. Choose **Domain**, not "URL prefix". Enter `joelhess.com` and click **Continue**. A Domain property covers every
   subdomain, including both hostnames above.
4. Google shows a TXT record of the form `google-site-verification=AbC123…`. Copy the whole value. Keep this tab open.
5. In a second tab, add the TXT record at NameBright, using the same steps as section 2 below:

   | Field | Value |
   |---|---|
   | Type | `TXT` |
   | Host / Name | `@`, or leave blank if NameBright rejects `@`. Both mean the root domain. |
   | Value / Text | the full `google-site-verification=…` string |
   | TTL | the default, or `3600` |

6. Save, go back to the Search Console tab, and click **Verify**. If Google says the record was not found, wait 5 to 15
   minutes and click **Verify** again.
7. **Leave the TXT record in place permanently.** Google rechecks it, and removing it loses the verification.

## 2. Add the two CNAME records at NameBright

1. Sign in at **https://www.namebright.com**.
2. Open **My Domains** and click **joelhess.com**.
3. Open the domain's DNS page. Depending on the screen it is labelled **DNS Records**, **Manage DNS** or
   **DNS Management**.
4. Look through the existing records for any record whose host is `comply` or `api.comply`, of type A, AAAA or CNAME. If
   there is one, delete it first: a name with a CNAME cannot hold any other record.
5. Click **Add Record** (or **Add New Record**) and create the first record:

   | Field | Value |
   |---|---|
   | Type | `CNAME` |
   | Host / Name | `comply` |
   | Points to / Value / Target | `ghs.googlehosted.com` |
   | TTL | the default, or `3600` |

6. Save, then add the second record the same way:

   | Field | Value |
   |---|---|
   | Type | `CNAME` |
   | Host / Name | `api.comply` |
   | Points to / Value / Target | `ghs.googlehosted.com` |
   | TTL | the default, or `3600` |

7. Save.

When filling in the records:

- **Host field.** Enter only the part before `joelhess.com`. NameBright appends the domain itself, so `comply`
  becomes `comply.joelhess.com` and `api.comply` becomes `api.comply.joelhess.com`. Typing
  `comply.joelhess.com` in the Host field would create `comply.joelhess.com.joelhess.com`.
- **Trailing dot.** If NameBright rejects `ghs.googlehosted.com.` with a trailing dot, enter it without the dot. Both mean
  the same target.
- **Leave everything else alone.** Do not change the root (`@`) records, `www`, or any MX or other TXT records. Email and
  any existing site depend on them.

## 3. Check the records

NameBright changes usually appear within minutes, and can take up to an hour. From a terminal:

```bash
dig +short TXT joelhess.com | grep google-site-verification
dig +short CNAME comply.joelhess.com
dig +short CNAME api.comply.joelhess.com
```

Expected:

- **The first command** prints the `google-site-verification=…` value.
- **The other two** each print `ghs.googlehosted.com.`

To rule out a stale local cache, ask NameBright's nameserver directly:

```bash
dig +short CNAME comply.joelhess.com @ns1.namebrightdns.com
```

## 4. Troubleshooting

| Symptom | Likely cause | Fix |
|---|---|---|
| A `dig` CNAME query prints nothing | The record has not appeared yet, or the Host field is wrong | Wait 15 minutes. Then check the Host field holds `comply` or `api.comply` only. |
| `dig` prints something other than `ghs.googlehosted.com.` | An old record with the same name is still there | Delete the old A, AAAA or CNAME record for that host. |
| `comply.joelhess.com.joelhess.com` exists | The full hostname was typed into the Host field | Delete that record and re-add it with Host `comply`. |
| Search Console verification fails | The TXT record has not appeared yet, or it went on a subdomain | Check `dig +short TXT joelhess.com`. The TXT record must be on the root (`@`). |
| Later, Terraform refuses to create a domain mapping | The applying account is not a verified owner | In Search Console, open **Settings**, then **Users and permissions**, and add the `gcloud config get-value account` account as an **Owner**. |

## 5. What happens next

Once all three `dig` checks pass, continue with step 3 of
[operations.md, "Custom domains" → "First setup"](operations.md#custom-domains). That step and every later one change GCP
or Identity Platform, and each needs explicit approval before it runs:

1. Add `comply.joelhess.com` to Identity Platform's authorized domains.
2. Build and push the comply-web image, and pin its digest as `web_image`.
3. Apply A: the domain mappings and the second CORS origin.
4. Wait until both certificates are provisioned. This usually takes 15 to 60 minutes and can take up to 24 hours.
5. Apply B: point comply-web at `https://api.comply.joelhess.com`.
6. Run the checks and record the evidence.

To undo the DNS side, see "Rollback" in the same section of `operations.md`. The two CNAMEs are deleted last, after the
mappings are removed. Keep the Search Console TXT record.
