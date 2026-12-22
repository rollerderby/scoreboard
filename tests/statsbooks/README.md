# Blank statsbooks for the tests

The statsbook tests export games into WFTDA's blank statsbooks and read them
back. WFTDA doesn't allow the statsbook to be distributed, so the files are not
in this repository (`*.xlsx` is ignored). Download them into this folder once,
and again when WFTDA releases a new version:

- https://static.wftda.com/stats/wftda-statsbook-full-A4.xlsx
- https://static.wftda.com/stats/wftda-statsbook-full-us-letter.xlsx

A test that needs a missing file fails with a message pointing here. CircleCI
downloads both files for every build, so a new statsbook that breaks the export
or import shows up as a failing build.
