# Security policy

## Report privately

Use [GitHub private vulnerability reporting](https://github.com/carstenartur/document-core/security/advisories/new)
if enabled. Otherwise request a private contact from
[Carsten Hammer](https://github.com/carstenartur) without disclosing details.
Keep vulnerabilities and reproducers out of public issues and pull requests.

In the private report, identify the BOM version or commit, affected modules,
provider IDs, runtime, configured limits and observed impact. Include minimal
synthetic reproduction steps. Omit customer jobs, credentials, printer
addresses and proprietary resources. Fixes target `main` during the alpha series.

## Host responsibilities

- Load only trusted plugins. [Discovery](README.md#add-or-select-a-plugin)
  runs constructors before selection. Provider effect declarations depend
  on the implementation. Review ImageIO registration separately.
- Isolate untrusted jobs with time, memory and output limits. `DocumentJob`
  budgets cover page delivery, replay work, pixel visits and raster bands.
  Bound parser, font, codec and cache use separately.
- Restrict external resources and program execution to explicitly authorized
  jobs. Authorize the printer and destination independently of page encoding.
- Protect previews, diagnostics and temporary files like the original job.
  Close caller-owned streams and discard partial output on failure.
