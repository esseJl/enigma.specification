# Security

## Reporting a vulnerability

Please use [private vulnerability reporting](https://github.com/esseJl/enigma.specification/security/advisories/new)
on GitHub and do not open a public issue. Include the version, a description of the impact and, if possible,
a request that shows the problem.

## Supported versions

Fixes are made for the latest minor version of 3.x. Version 2.x is no longer maintained.

## What Enigma protects, and what it does not

Requests are considered untrusted. Clients can only use fields that the DTO declares, values are always
bound as parameters, and the cost of a request is limited by the settings in
[docs/usage.md](docs/usage.md#limits). A way around any of these is a vulnerability.

Enigma does not decide who may call your endpoint or see which rows. Use the security features of your
framework and `internalFilter()`. Results of `queryAs` with an entity class expose all attributes to
filters except those marked with `@DisableSpecificationQuery`.
