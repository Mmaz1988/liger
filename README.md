# Linguistic graph expansion and rewriting (LiGER)

This repository contains the LiGER system for expanding linguistic annotations. Inspired by a proposal in Ide & Bunt (2010), linguistic annotations are translated into "abstract" graph representations that may be expanded using the present system (The graph structure proposed here is more simple than the one proposed in Ide & Bunt). Presently, the system provides native support for the output produced by XLE grammars and for the output produced by the dependency parser of the Stanford CoreNLP (i.e. universal dependencies). Furthermore, the system makes use of the Glue Semantics Workbench (GSWB) making it particularly useful for formal semantic analysis. The system is embedded into a micro-service architecture based on Spring Boot. This component is currently under development (see https://github.com/Mmaz1988/abstract-syntax-annotator-client for a small Demo). 


# Licensing
The abstract-syntax-annotator
Copyright 2021 Mark-Matthias Zymla.
This file is part of the abstract-syntax-annotator.
The abstract-syntax-annotator is free software and distributed under the conditions of the GNU General Public License,
without any warranty.
You should have received a copy of the GNU General Public License along with the source code.
If not, please visit http://www.gnu.org/licenses/ for more information.

# Requirements:

- This system uses Java. [OpenJDK](https://jdk.java.net/13/) is used for development. Support for other versions is not guaranteed, but please contact me if there are issues. 

# Installation:
1. To install this repository, simply import it as a maven project into your IDE. 

# Running from Jar file

- Build the jar with `mvn package` (it lands in `target/liger-<version>.jar`; xleplusglue ships it as `jars/liger.jar`)
- Download the resources folder from this repository

Now you're ready to execute the jar file by navigating to the folder containing the jar file in the shell/terminal and executing the following command(replace path\to\resources with the path to the copy of resources stored on your computer):
```
java -jar liger-<version>.jar -res path/to/resources/
```

To use the micro-service version with the web interface use the "-web" command line argument like so: 

```
java -jar liger-<version>.jar -res path/to/resources/ -web
```

LiGER finds XLE in the folder named by the environment variable `XLEPATH` (the one that holds
`bin/xle`), else in `/Applications/xle`, `/xle`, `/opt/xle` or `/usr/local/xle`, else on `PATH`. The
web service keeps the grammar and rule set it has loaded in xleplusglue's storage API
(`GRAMMAR_STORE_URL`, default `http://localhost:8083`) under the name `LIGER_NAME` (default
`default`) and loads them again when it starts. `GET /health` names the loaded grammar, or says why
there is none. Two LiGERs that share a storage API need different names.

# Command line arguments 

The following table presents the possible command line arguments: 

| `command line argument`  | `effect`                                                                            |
|--------------------------|-------------------------------------------------------------------------------------| 
| `-res [path/to/folder/]` | `obligatory argument pointing to the resource folder in the repository`             |
| `-web`                   | `used to run the system as a micro-service`                                         |
| `-i [path/to/file]`      | `used to specify an input file (XLE output; .pl file)`                              |
| `-o [path/to/file]`      | `specify an output file`                                                            |
| `-rf [path/to/file]`     | `specify a rule file (see "resources/testFiles" for examples)`                      |
| `-dep/-lfg`              | run interactive mode with dependency or XLE parser, when no input file is specified |
| `-g [path/to/grammar]`   | `XLE grammar (.lfg or .lfg.glue) for a sentence typed in; else LIGER_GRAMMAR`       |
| `-mc`                    | `Collect meaning constructors and print them GSWB ready`                            |


# Notes

- XLE interactive mode is not generally supported due to complications with the XLE interface

### Planned features:

- Packed linguistic rewriting
- Distributing rules across multiple files
- adding identifiers for linguistic dictionaries (done)
-Streamlined interface for importing linguistic annotations

# Using the system

The system can be used to rewrite and expand linguistic annotations. Input needs to be translated into a fact-based graph representation consisting of a (mother) node reference, a relation label, and either a (daugther) node reference or a string value. This is done natively for XLE putput and for the output of the Universal Dependency parser contained in the Stanford CoreNLP. 

The rewrite rules are specified by means of the `-rf [path/to/file]` argument. They are applied one after another, given the left-hand side matches the input structure combined with the previously added structures. The following example illustrates how the rules can be used to produce a universal quantifier based on a universal dependency parse. The input is a list of facts provided by a universal dependency parse.

## Input
`[ #2 det #1,  #1 TOKEN every,  #1 POS DT,  #1 LEMMA every,  #3 nsubj #2,  #2 TOKEN man,  #2 POS NN,  #2 LEMMA man,  #0 root #3,  #3 TOKEN loves,  #3 POS VBZ,  #3 LEMMA love,  #5 det #4,  #4 TOKEN a,  #4 POS DT,  #4 LEMMA a,  #3 obj #5,  #5 TOKEN woman,  #5 POS NN,  #5 LEMMA woman]`

This input can be expanded by adding partial semantic representations. The following rules illustrate, how a universal quantifier can be added in several steps, based on the treatment of universal quantifiers in Glue semantics, in particular, in Dalrymple (1999). First, the additional structures `VAR` and `RESTR` are introduced. Using these additional nodes the restrictor of the quantifier is defined based on the element that the quantifier attaches to (in this case "man"). Finally, the quantifier is derived from the semantics of the noun phrase and the semantics of the rest of the sentence, or more concretely, the semantics of the element that dominates the noun phrase. 

## Rewrite rules
```
//Setup for Quantifier
#a ^(det) #b ==> #b SEM #c & #c VAR #d & #c RESTR #e.

//predicative NP (restrictor of quantifier)
#a SEM #b VAR #c & #b RESTR #d & #a TOKEN %a ==> #a GLUE [/x_e.%a(x)] : (#c -o #d).

//universal quantifier
#a ^(det) #b SEM #c VAR #d & #c RESTR #e &
#a TOKEN %a & %a == every &
#b ^(%) #f SEM #g
==> #c GLUE [/P_<e,t>.[/Q_<e,t>.Ax_e[P(x) -> Q(x)]]] : ((#d -o #e) -o ((#c -o #g) -o #g)).
```
The resulting partial semantic representations are shown in (note that the rules above add further additional structures omitted in the example below): 

```
 #2 GLUE [/x_e.man(x)] : (10 -o 12)
 #8 GLUE [/P_<e,t>.[/Q_<e,t>.Ax_e[P(x) -> Q(x)]]] : ((10 -o 12) -o ((8 -o 6) -o 6))
```
The flag `-mc` allows to extract meaning constructors and unpacks ambuous structures. The resulting output can be used to produce glue proofs via the Glue semantics workbench (see [GSWB](https://github.com/Mmaz1988/GlueSemWorkbench_v2/tree/pure%2Bdrt)). 


```
Result of the Glue derivation:
6 : ∃x[woman(x) ∧ ∀y2[man(y2) → ∃e[love(e) ∧ agent(e,y2) ∧ theme(e,x)]]]
6 : ∀y2[man(y2) → ∃x[woman(x) ∧ ∃e[love(e) ∧ agent(e,y2) ∧ theme(e,x)]]]

Done
```

# Rule syntax: a quick intro

- Rules consist of a left-hand side and a right hand side separated by "==>". The end of a rule is indicated by a "." 
- Graph nodes are referred to via variable names starting with "#", e.g. #a,#b,#c,...
- Relation labels can be any strings used in the syntactic input or in facts introduced by previous rules
- Values are any strings following relation labels. They are limited by a new element in the rule (e.g. variables, conjunctions,==>) or by the "."
- Variables over values are referred to via variable names starting with "%", e.g. %a,%b,%c,...

Simple graph matching can be achieved by defining mother nodes, relation labels and daughter nodes. Several edges can be concatenated, as shown in the following example:

```
#a SEM #b VAR #c & #b RESTR #d & #a TOKEN %a
```

In directed graphs, such as f-structures and UD structures, functional application can be used to check for dominance relations without specifiying intermediate graph nodes. In the following examples "#g" and "#h" refer to the same structural nodes, but the dominance relation between them is checked in a different order by virtue of the "!"(identifying sub-structures) and "^"(identifying super structures) operators. 

```
#g !(COMP>TNS-ASP) #h
```

```
#h ^(TNS-ASP>COMP) #g
```

Functional application can also be extended to functional uncertainty by adding the "*" operator, indicating that the corresponding relation label occurs one or more times.


```
#g !(COMP*>TNS-ASP) #h
```

Values and value variables can be compared for equality or non-equality (however, note that some instances of equality can also be checked via unification):

```
TENSE %a & %a == past       //corresponds to TENSE past
TENSE %a & %a != past 
```

Values can be looked up in a lexicon, stored in resources via the predicate `lex/2`:

```
#a POS MD & #a TOKEN %a ==> #a MORPH #b & #b FIN '+' & #b FORM 'lex(%a,tense)' & #b HEAD %a.
```

The dictionary is a text file sorting values in categories. `>name` starts a dictionary (the second
argument of `lex/2`), each entry is `***` followed by a `#LABEL` and one or more lines of values:

```
>tense
***
#FUTURE_PREDICTION
threaten, vow, promise, pressure, force, urge, warn, indicate, insist, postpone, should
***
#FUTURE_POSSIBLE
will
```

`lex/2` is evaluated while variables are substituted into a rule's output, so it needs
`--replace(true)`. A bound value is looked up without its quotes (`'past'` matches `past`). The first
matching label is returned, `undefined` if none matches; a `lex(...)` naming an unknown dictionary is
left as it is. Which dictionaries exist is set by the loaded LiGER config (below); a single rule
file activates none. Before any rule set is loaded it is `<resources>/dicts/ling_dict_eng.txt`. A
rule file can add a dictionary of its own with a directive on its own line:

```
--lexicon(../dicts/my_dict.txt)
```

### LiGER configs

Instead of a single rule file, the web service's `/load_rules` accepts a LiGER config
(`*.liger.yaml`). A config belongs to a grammar and lives in the grammar's folder or its `liger/`
folder, e.g. `grammars/dev/lfgxdrt_inference_grammar/liger/lfgxdrt.liger.yaml` in xleplusglue.
Paths are relative to the config file:

```yaml
scope: .              # the folder its files belong in (default: the config's folder)
semantics:            # rules applied to the parse before semantic composition (GSWB)
  - semantics/degree_rules_lfgxdrt.liger
pragmatics:           # post-processing rules, applied to the merged syntax + DRS
  - pragmatics/core.liger
  - pragmatics/presupposition.liger
  - pragmatics/pronouns.liger
lexica:               # dictionaries for lex/2, available to all rules above
  - dicts/ling_dict_eng.txt
axioms:               # TPTP axiom files, for the client's axioms editor
  - axioms/degree_axioms.txt
```

`scope` is a boundary, not a base for paths: files outside it are allowed, but logged and marked
in `/config_tree`. Loading a grammar and loading a config are separate steps; `/list_configs`
names a grammar's configs (its folder and its `liger/` folder only, so a loose grammar beside a
grammar folder is not offered the other grammar's config).

`axioms` are concatenated the same way (with `%` marker lines, TPTP's comment character) and
returned for the client to load into its axioms editor; LiGER itself does not use them.

The rule files of a stage are concatenated in order, so templates and hierarchies defined in an
earlier file are visible to later ones (and a `--replace(true)` in any of them applies to the whole
stage). `/load_rules` answers with the assembled `semantics` and `pragmatics` rule text and makes the
config's `lexica` the globally active ones: one config is active at a time. A config gets exactly
what it lists; nothing is inherited from a default config. A single rule file is the semantics
stage and nothing else: no pragmatics, so it cannot be post-processed (the client blocks
post-processing and says so), no lexica and no axioms. `/config_tree` lists a config's files per
field without reading them. Configs are not yet supported in CLI mode
(`docs/plans/CONFIG_CLI_TODO.md`).

For XLE, there exists a special predicate `strip/1` that reduces the values of `PRED`s to their lemmas (more concretely, string values in the lexicon). 

```
#a PRED %a 
`%a == semform('seem',5,[var(8)],[var(2)])
strip(%a) == 'seem'
````



