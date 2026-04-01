# Samples

This repository contains minimal applications in various languages.

## Layout

- `app/`: sample applications
- `app/countuppercase/`: a simple Java modular application

## countuppercase

`countuppercase` is a Java module named `countuppercase` with main class `countuppercase.Main`.

Build the modular JAR:

```bash
app/countuppercase/build.sh
```

Run it:

```bash
java --module-path app/countuppercase/build/jar -m countuppercase HELLO There
```
