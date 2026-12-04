# V04 Live Verify — RLM explores real IPEDS via SQL source tools

DB: `/Users/darylroberts/Downloads/output.db` (IPEDS 2022, 59 tables). Model: `google/gemini-2.5-flash`.

## Tool docstrings the model was given

```
### list-tables
PURPOSE — List every user table in the SQLite source (internal sqlite_*
   tables excluded). Each table is a class candidate (table -> ontology class).
   This is your starting point: see what's in the database before you read any
   schema. Loads ZERO row data.

   EXAMPLE
     (list-tables)
     ;; => ["CIPCodes" "HD2022" "IC2022" ...]   ;; e.g. the 59 IPEDS tables

   RETURNS — a vector of table-name strings, alphabetically sorted. Empty vector
   for a database with no user tables.

### table-schema
PURPOSE — Read one table's COLUMNS + TYPES (plus primary-key and nullability)
   without reading any rows. Each column is a property candidate (column ->
   datatype property); the primary key tells you the individual's identity
   column. Use after list-tables to design what a table contributes to the graph.

   EXAMPLE
     (table-schema "employee")
     ;; => [{:name "id"      :type "INTEGER" :primary-key true  :nullable false :default nil}
     ;;     {:name "name"    :type "TEXT"    :primary-key false :nullable false :default nil}
     ;;     {:name "salary"  :type "REAL"    :primary-key false :nullable true  :default nil}
     ;;     {:name "dept_id" :type "INTEGER" :primary-key false :nullable true  :default nil}]

   RETURNS — a vector of column maps {:name :type :primary-key :nullable
   :default}, in column order. Empty vector if the table has no columns or does
   not exist (no exception for a missing table — PRAGMA returns nothing).

### foreign-keys
PURPOSE — List the DECLARED foreign-key edges out of one table. Each FK is a
   relationship candidate (foreign key -> object property): a directional
   table->table link the RLM can author as a graph edge. Use to discover how
   tables connect before designing relationships.

   NOTE — this returns only FKs DECLARED in the schema. Some databases (IPEDS
   among them) declare no FKs and instead link tables by SHARED KEY COLUMNS
   (e.g. UNITID, CIPCODE appearing in many tables). When this returns [], scan
   table-schema across tables for repeated id/code columns and sample-rows to
   confirm the join — those shared keys are real relationships too.

   EXAMPLE
     (foreign-keys "employee")
     ;; => [{:from-table "employee" :from-column "dept_id"
     ;;      :to-table "department" :to-column "id"}]

   RETURNS — a vector of edge maps {:from-table :from-column :to-table
   :to-column}. Empty vector when the table declares no foreign keys.

### sample-rows
PURPOSE — Read a small, BOUNDED sample of rows from one table — never the
   whole table. Each row is an individual candidate (row -> A-box individual);
   the sample shows you real values so you can decide which columns carry labels,
   ids, descriptions, codes. Safe on a 6,000-row or 6,000,000-row table alike:
   the result is hard-capped inside the tool.

   EXAMPLE
     (sample-rows "department")            ;; default cap
     ;; => [{:id 1 :name "Engineering"} {:id 2 :name "Sales"}]

     (sample-rows "HD2022" {:limit 5})     ;; ask for 5
     ;; => [{:UNITID 100654 :INSTNM "Alabama A & M University" ...} ...]

   RETURNS — a vector of row maps (column-keyword -> value), at most the cap
   (default 100). A :limit above the hard cap is clamped — you can never dump the
   whole table. Empty vector for an empty table.

### query
PURPOSE — Run a READ-ONLY, BOUNDED SELECT for targeted exploration the fixed
   tools don't cover: a join across tables, a DISTINCT scan of a code column, a
   COUNT, a filtered lookup. Use when list-tables / table-schema / sample-rows
   aren't specific enough. The result is hard-capped — never a full-table dump.

   EXAMPLE
     (query "SELECT DISTINCT STABBR FROM HD2022")
     ;; => [{:STABBR "AL"} {:STABBR "AK"} ...]

     (query "SELECT e.name, d.name AS dept FROM employee e
              JOIN department d ON e.dept_id = d.id")
     ;; => [{:name "Ada" :dept "Engineering"} ...]

     (query "SELECT name FROM department" {:limit 10})   ;; bound it yourself

   RETURNS — a vector of result-row maps (column-keyword -> value), at most the
   cap (default 100; an over-cap :limit is clamped). READ-ONLY: any INSERT /
   UPDATE / DELETE / CREATE / DROP / ALTER, or a stacked statement, is REJECTED
   with a clear error and the source is never modified.
```

## Captured transcript

### list-tables (real IPEDS)

```clojure
{:ok
 ["ADM2022"
  "AL2022"
  "C2022DEP"
  "C2022_A"
  "C2022_B"
  "C2022_C"
  "CIPCodes"
  "CUSTOMCGIDS2022"
  "DRVADM2022"
  "DRVAL2022"
  "DRVC2022"
  "DRVEF122022"
  "DRVEF2022"
  "DRVF2022"
  "DRVGR2022"
  "DRVHR2022"
  "DRVIC2022"
  "DRVOM2022"
  "EAP2022"
  "EF2022"
  "EF2022A"
  "EF2022A_DIST"
  "EF2022B"
  "EF2022C"
  "EF2022CP"
  "EF2022D"
  "EFFY2022"
  "EFFY2022_DIST"
  "EFIA2022"
  "F2122_F1A"
  "F2122_F2"
  "F2122_F3"
  "FLAGS2022"
  "Filenames22"
  "GR200_22"
  "GR2022"
  "GR2022_GENDER"
  "GR2022_L2"
  "GR2022_PELL_SSL"
  "HD2022"
  "IC2022"
  "IC2022Mission"
  "IC2022_AY"
  "IC2022_PCCAMPUSES"
  "IC2022_PY"
  "OM2022"
  "S2022_IS"
  "S2022_NH"
  "S2022_OC"
  "S2022_SIS"
  "SAL2022_IS"
  "SAL2022_NIS"
  "SFA2122_P1"
  "SFA2122_P2"
  "SFAV2122"
  "Tables22"
  "sectiontable22"
  "valuesets22"
  "vartable22"]}
```

### table-schema HD2022

```clojure
[{:name "UNITID",
  :type "INTEGER",
  :primary-key true,
  :nullable true,
  :default nil}
 {:name "INSTNM",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "IALIAS",
  :type "TEXT",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "ADDR",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CITY",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "STABBR",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "ZIP",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "FIPS",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "OBEREG",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CHFNM",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CHFTITLE",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "GENTELE",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "EIN",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "UEIS",
  :type "TEXT",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "OPEID",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "OPEFLAG",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "WEBADDR",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "ADMINURL",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "FAIDURL",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "APPLURL",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "NPRICURL",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "VETURL",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "ATHURL",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "DISAURL",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "SECTOR",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "ICLEVEL",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CONTROL",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "HLOFFER",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "UGOFFER",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "GROFFER",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "HDEGOFR1",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "DEGGRANT",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "HBCU",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "HOSPITAL",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "MEDICAL",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "TRIBAL",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "LOCALE",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "OPENPUBL",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "ACT",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "NEWID",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "DEATHYR",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CLOSEDAT",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CYACTIVE",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "POSTSEC",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "PSEFLAG",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "PSET4FLG",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "RPTMTH",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "INSTCAT",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "C21BASIC",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "C21IPUG",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "C21IPGRD",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "C21UGPRF",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "C21ENPRF",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "C21SZSET",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "C18BASIC",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "C15BASIC",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CCBASIC",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CARNEGIE",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "LANDGRNT",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "INSTSIZE",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "F1SYSTYP",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "F1SYSNAM",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "F1SYSCOD",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CBSA",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CBSATYPE",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CSA",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "COUNTYCD",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "COUNTYNM",
  :type "varchar",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CNGDSTCD",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "LONGITUD",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "LATITUDE",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "DFRCGID",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "DFRCUSCG",
  :type "INTEGER",
  :primary-key false,
  :nullable true,
  :default nil}]
```

### table-schema CIPCodes

```clojure
[{:name "CIPFamily",
  :type "TEXT",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CIPCode",
  :type "TEXT",
  :primary-key true,
  :nullable true,
  :default nil}
 {:name "CIPTitle",
  :type "TEXT",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CIPDefinition",
  :type "TEXT",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "Action",
  :type "TEXT",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "TextChange",
  :type "TEXT",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "CrossReferences",
  :type "TEXT",
  :primary-key false,
  :nullable true,
  :default nil}
 {:name "Examples",
  :type "TEXT",
  :primary-key false,
  :nullable true,
  :default nil}]
```

### foreign-keys HD2022 (declared)

```clojure
[]
```

### sample-rows HD2022 limit 3 (bounded)

```clojure
[{:NPRICURL
  "www.aamu.edu/admissions-aid/tuition-fees/net-price-calculator.html",
  :ADMINURL "https://www.aamu.edu/admissions-aid/index.html",
  :HOSPITAL 2,
  :DEATHYR -2,
  :LANDGRNT 1,
  :STABBR "AL",
  :GENTELE "2563725000",
  :CARNEGIE 16,
  :CHFNM "Dr. Daniel K. Wims",
  :CLOSEDAT "-2        ",
  :RPTMTH 1,
  :MEDICAL 2,
  :CYACTIVE 1,
  :CBSATYPE 1,
  :VETURL " ",
  :C21UGPRF 10,
  :CONTROL 1,
  :ICLEVEL 1,
  :TRIBAL 2,
  :UNITID 100654,
  :WEBADDR "www.aamu.edu/",
  :DEGGRANT 1,
  :SECTOR 1,
  :C21BASIC 18,
  :INSTNM "Alabama A & M University",
  :OPENPUBL 1,
  :DFRCGID 107,
  :LONGITUD -86.568502,
  :OPEID "00100200  ",
  :HDEGOFR1 12,
  :C15BASIC 18,
  :DFRCUSCG 1,
  :C21IPGRD 18,
  :GROFFER 1,
  :PSEFLAG 1,
  :UEIS "JDVGS67MSLH7",
  :NEWID -2,
  :LOCALE 12,
  :CSA 290,
  :PSET4FLG 1,
  :IALIAS "AAMU",
  :INSTSIZE 3,
  :F1SYSNAM
  "-2                                                                              ",
  :OBEREG 5,
  :APPLURL
  "https://www.aamu.edu/admissions-aid/undergraduate-admissions/apply-today.html",
  :COUNTYCD 1089,
  :EIN "636001109 ",
  :CHFTITLE "President",
  :F1SYSTYP 2,
  :UGOFFER 1,
  :CNGDSTCD 105,
  :CITY "Normal",
  :ACT "A",
  :F1SYSCOD "-2",
  :ATHURL " ",
  :HBCU 1,
  :FIPS 1,
  :CCBASIC 18,
  :POSTSEC 1,
  :OPEFLAG 1,
  :DISAURL
  "https://www.aamu.edu/administrativeoffices/VADS/Pages/Disability-Services.aspx",
  :COUNTYNM "Madison County",
  :ADDR "4900 Meridian Street",
  :HLOFFER 9,
  :CBSA 26620,
  :C21SZSET 14,
  :FAIDURL "https://www.aamu.edu/admissions-aid/financial-aid/",
  :INSTCAT 2,
  :C21IPUG 16,
  :ZIP "35762",
  :C18BASIC 18,
  :C21ENPRF 4,
  :LATITUDE 34.783368}
 {:NPRICURL
  "https://tcc.ruffalonl.com/University of Alabama at Birmingham/Freshman-Students",
  :ADMINURL "https://www.uab.edu/admissions/",
  :HOSPITAL 1,
  :DEATHYR -2,
  :LANDGRNT 2,
  :STABBR "AL",
  :GENTELE "2059344011",
  :CARNEGIE 15,
  :CHFNM "Ray L. Watts",
  :CLOSEDAT "-2        ",
  :RPTMTH 1,
  :MEDICAL 1,
  :CYACTIVE 1,
  :CBSATYPE 1,
  :VETURL "https://www.uab.edu/students/veterans",
  :C21UGPRF 9,
  :CONTROL 1,
  :ICLEVEL 1,
  :TRIBAL 2,
  :UNITID 100663,
  :WEBADDR "https://www.uab.edu/",
  :DEGGRANT 1,
  :SECTOR 1,
  :C21BASIC 15,
  :INSTNM "University of Alabama at Birmingham",
  :OPENPUBL 1,
  :DFRCGID 92,
  :LONGITUD -86.799345,
  :OPEID "00105200  ",
  :HDEGOFR1 11,
  :C15BASIC 15,
  :DFRCUSCG 1,
  :C21IPGRD 14,
  :GROFFER 1,
  :PSEFLAG 1,
  :UEIS "YND4PLMC9AN7",
  :NEWID -2,
  :LOCALE 12,
  :CSA 142,
  :PSET4FLG 1,
  :IALIAS "UAB",
  :INSTSIZE 5,
  :F1SYSNAM
  "The University of Alabama System                                                ",
  :OBEREG 5,
  :APPLURL "https://www.uab.edu/admissions/apply",
  :COUNTYCD 1073,
  :EIN "636005396 ",
  :CHFTITLE "President",
  :F1SYSTYP 1,
  :UGOFFER 1,
  :CNGDSTCD 107,
  :CITY "Birmingham",
  :ACT "A",
  :F1SYSCOD "101050",
  :ATHURL "https://www.uab.edu/registrar/students",
  :HBCU 2,
  :FIPS 1,
  :CCBASIC 15,
  :POSTSEC 1,
  :OPEFLAG 1,
  :DISAURL "https://www.uab.edu/students/disability/",
  :COUNTYNM "Jefferson County",
  :ADDR "Administration Bldg Suite 1070",
  :HLOFFER 9,
  :CBSA 13820,
  :C21SZSET 15,
  :FAIDURL "https://www.uab.edu/cost-aid/",
  :INSTCAT 2,
  :C21IPUG 14,
  :ZIP "35294-0110",
  :C18BASIC 15,
  :C21ENPRF 5,
  :LATITUDE 33.505697}
 {:NPRICURL "https://www2.amridgeuniversity.edu:9091/",
  :ADMINURL "https://www.amridgeuniversity.edu/admissions/",
  :HOSPITAL 2,
  :DEATHYR -2,
  :LANDGRNT 2,
  :STABBR "AL",
  :GENTELE "33438738777550",
  :CARNEGIE 51,
  :CHFNM "Michael C.Turner",
  :CLOSEDAT "-2        ",
  :RPTMTH 1,
  :MEDICAL 2,
  :CYACTIVE 1,
  :CBSATYPE 1,
  :VETURL "https://www.amridgeuniversity.edu/admissions/military/",
  :C21UGPRF 5,
  :CONTROL 2,
  :ICLEVEL 1,
  :TRIBAL 2,
  :UNITID 100690,
  :WEBADDR "https://www.amridgeuniversity.edu/",
  :DEGGRANT 1,
  :SECTOR 2,
  :C21BASIC 20,
  :INSTNM "Amridge University",
  :OPENPUBL 1,
  :DFRCGID 125,
  :LONGITUD -86.17401,
  :OPEID "02503400  ",
  :HDEGOFR1 12,
  :C15BASIC 20,
  :DFRCUSCG 2,
  :C21IPGRD 18,
  :GROFFER 1,
  :PSEFLAG 1,
  :UEIS "RB27R4GLDKE7",
  :NEWID -2,
  :LOCALE 12,
  :CSA 388,
  :PSET4FLG 1,
  :IALIAS "Southern Christian University  Regions University",
  :INSTSIZE 1,
  :F1SYSNAM
  "-2                                                                              ",
  :OBEREG 5,
  :APPLURL "https://www.amridgeuniversity.edu/myamridge/",
  :COUNTYCD 1101,
  :EIN "237034324 ",
  :CHFTITLE "President",
  :F1SYSTYP 2,
  :UGOFFER 1,
  :CNGDSTCD 102,
  :CITY "Montgomery",
  :ACT "A",
  :F1SYSCOD "-2",
  :ATHURL " ",
  :HBCU 2,
  :FIPS 1,
  :CCBASIC 21,
  :POSTSEC 1,
  :OPEFLAG 1,
  :DISAURL "https://www.amridgeuniversity.edu/studentservices/",
  :COUNTYNM "Montgomery County",
  :ADDR "1200 Taylor Rd",
  :HLOFFER 9,
  :CBSA 33860,
  :C21SZSET 6,
  :FAIDURL "https://www.amridgeuniversity.edu/financialaid/",
  :INSTCAT 2,
  :C21IPUG 20,
  :ZIP "36117-3553",
  :C18BASIC 20,
  :C21ENPRF 6,
  :LATITUDE 32.362609}]
```

### query CREATE TABLE (must be rejected)

```clojure
{:error
 "query is READ-ONLY and accepts a SINGLE SELECT (or WITH / PRAGMA / EXPLAIN) statement only. Writes (INSERT/UPDATE/DELETE), DDL (CREATE/DROP/ALTER), and stacked statements (`SELECT 1; DROP ...`) are rejected. To read a table use sample-rows; to inspect schema use table-schema / foreign-keys. Got: \"CREATE TABLE evil (x INTEGER)\""}
```

### query unbounded SELECT row count (capped)

```clojure
100
```

### LLM schema+key-links description (REAL model)

```clojure
{:ok
 {:description
  "The database appears to contain information related to educational institutions, likely from a survey or census. The \"HD2022\" table provides core institutional data such as name, address, and various identifiers. The \"IC2022\" table details institutional characteristics, possibly related to offerings, services, and policies. The \"CIPCodes\" table seems to be a lookup table for Classification of Instructional Programs (CIP) codes. Although there are no explicitly declared foreign keys, a prominent shared key column is \"UNITID\". This column is present in both the \"HD2022\" and \"IC2022\" tables and likely serves as the primary identifier to link an institution's general information with its specific characteristics."}}
```