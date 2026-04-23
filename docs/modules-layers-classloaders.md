# Modules, ModuleLayers, and ClassLoaders

This note is about the runtime JPMS model: named `Module` objects, `ModuleLayer`s,
and `ClassLoader`s after resolution has already happened.

## The short version

- A `Module` is a run-time unit of encapsulation.
  It has a name, packages, and rules such as "reads", "exports", and "opens".
- A `ModuleLayer` is a run-time container of named modules.
  It is created from a resolved `Configuration` plus a mapping from each module
  name to a `ClassLoader`.
- A `ClassLoader` loads classes and resources.
  It is related to modules, but a layer is not itself a class loader hierarchy.

The most important relationship is:

> A layer is a set of modules plus a module-to-loader mapping.

That means there is no general 1:1 relationship between layers and class
loaders:

- one loader can host several modules;
- one layer can use several loaders;
- different layers can reuse the same custom loader if the module-definition
  constraints are still satisfied.

## Main picture

```mermaid
flowchart TB
    subgraph boot["Boot Layer (special)"]
        JB["java.base"]
        BM["boot-layer module"]
        SM["startup module"]
    end

    subgraph app["Child Layer"]
        PM["plugin.module"]
        AM["app.module"]
    end

    BCL["bootstrap loader"]
    PCL["platform loader"]
    SYS["system loader"]
    SCL["shared custom loader"]

    AM -->|reads| PM
    AM -->|reads| JB
    PM -->|reads| BM

    JB --> BCL
    BM --> PCL
    SM --> SYS

    PM --> SCL
    AM --> SCL

    app -->|parent layer search| boot
```

How to read this:

- The boot layer sits at the bottom and is special.
  It already exists when the VM starts and contains `java.base`.
- The boot layer already uses built-in loaders.
  In practice that can include the bootstrap, platform, and system loaders.
- The child layer contains named modules created later from a resolved
  `Configuration`.
- `plugin.module` and `app.module` both belong to the child layer.
- Both modules are defined to the same loader here, which is a normal and
  supported arrangement.
- The diagram is schematic.
  It shows the relationships, not the exact loader for every real boot-layer
  module.
- Readability is a module graph concept.
  Loader parent delegation is separate.

## What each thing does

### `Module`

A `Module` is the runtime identity for a named module.
It answers questions such as:

- What is the module's name?
- Which packages belong to it?
- Which other modules does it read?
- Which packages are exported or opened, and to whom?
- Which layer contains it, if any?

Useful API points:

- `Module.getLayer()`
- `Module.canRead(...)`
- `Module.isExported(...)`
- `Module.isOpen(...)`

Important constraint:

- A module belongs to at most one layer.
  `Module.getLayer()` returns that layer or `null`.
  Unnamed modules always return `null`, and some runtime-generated named modules
  may also not be in a layer.

### `ModuleLayer`

A `ModuleLayer` is a runtime grouping of named modules.
It is created from:

- a resolved `Configuration`; and
- a mapping from each module name to a `ClassLoader`.

The layer is the thing that tells the VM, "these named modules now exist at
runtime, and here is the loader each one is defined to."

Useful API points:

- `ModuleLayer.boot()`
- `ModuleLayer.findModule(String)`
- `ModuleLayer.findLoader(String)`
- `ModuleLayer.defineModulesWithOneLoader(...)`
- `ModuleLayer.defineModulesWithManyLoaders(...)`
- `ModuleLayer.defineModules(...)`

Important constraints:

- A layer is not the resolver.
  Resolution happens earlier and produces a `Configuration`.
- A layer can have one or more parent layers, with an explicit search order.
- Parent layers are about finding modules in the layer graph.
  They are not the same thing as `ClassLoader.getParent()`.

### `ClassLoader`

A `ClassLoader` loads classes and resources.
In the JPMS world, a named module is defined *to* a specific loader.

That gives two related but different structures:

- the layer graph, used to locate modules and honor readability; and
- the loader delegation graph, used when class loaders delegate class/resource
  lookup to parent or peer loaders.

Important constraints:

- The loader setup must respect module readability.
- For custom `defineModules(...)`, the mapping function must not return `null`
  or the platform class loader.
- `ModuleLayer.findLoader(String)` returns the loader for a module, and may
  return `null` for the bootstrap loader.

## Parent layers versus parent class loaders

These are easy to confuse, but they are not the same mechanism.

### Parent layers

Parent layers answer:

- "If this layer doesn't contain module `X`, where should the VM search next?"
- "Which already-existing runtime module should a qualified export or read edge
  refer to?"

This is module-space navigation.

### Parent class loaders

Parent class loaders answer:

- "If this loader cannot load a class or resource itself, which loader does it
  delegate to?"

This is class/resource loading behavior.

They often line up in practice, but they do not have to be identical.

## Can the same class loader be shared between `ModuleLayer`s?

Yes, but only if defining the new layer does not violate the VM's
module-definition rules.

The safe mental model is:

> A class loader may be reused across layers, but the loader cannot end up with
> conflicting named-module definitions.

### Sharing cases

```text
Allowed: one layer, one shared loader

  Layer L1
    M1 --> Loader X
    M2 --> Loader X

Allowed with constraints: two layers reuse one custom loader

  Layer L1
    M1 --> Loader X

  Layer L2
    M2 --> Loader X

  This only works if adding M2 to Loader X does not conflict with what Loader X
  already has.

Not allowed: conflicting definitions to the same loader

  Layer L1
    p.alpha (package p) --> Loader X

  Layer L2
    p.beta  (package p) --> Loader X   // conflict: same package on same loader
```

### Practical rules for loader reuse

When a new layer is created, the mapping to a loader fails if any of these are
true:

- A module is mapped to a loader that already has a module of the same name
  defined to it.
- Two modules mapped to the same loader contain the same package.
- A module is mapped to a loader that has already defined classes in one of the
  module's packages.
- For custom `defineModules(...)`, the mapping function returns `null` or the
  platform class loader.

So the same custom loader can be shared between layers, but only when the
result is still a valid named-module setup for that loader.

## Two common layer creation styles

### One loader for all modules in the new layer

`ModuleLayer.defineModulesWithOneLoader(...)` is the "treat this layer as a
cohesive unit" option.

```java
ModuleLayer parent = ModuleLayer.boot();
Configuration cf = ...;   // already resolved
ClassLoader parentLoader = ClassLoader.getSystemClassLoader();

ModuleLayer.Controller controller =
        ModuleLayer.defineModulesWithOneLoader(
                cf,
                List.of(parent),
                parentLoader);

ModuleLayer layer = controller.layer();
ClassLoader loader = layer.findLoader("com.example.app");
```

This is a good fit when:

- the modules are deployed together;
- sharing one loader is fine; and
- you want simpler loading behavior.

### One loader per module in the new layer

`ModuleLayer.defineModulesWithManyLoaders(...)` is the "stronger per-module
isolation" option.

```java
ModuleLayer parent = ModuleLayer.boot();
Configuration cf = ...;   // already resolved
ClassLoader parentLoader = ClassLoader.getSystemClassLoader();

ModuleLayer.Controller controller =
        ModuleLayer.defineModulesWithManyLoaders(
                cf,
                List.of(parent),
                parentLoader);

ModuleLayer layer = controller.layer();
ClassLoader appLoader = layer.findLoader("com.example.app");
ClassLoader pluginLoader = layer.findLoader("com.example.plugin");
```

This is a good fit when:

- you want module-by-module loader isolation; or
- you want loading to follow per-module delegation behavior created by the JDK.

## A few non-obvious points

- The boot layer is special and already uses built-in loaders.
  It is not "just another" custom layer.
- `ModuleLayer.findLoader(name)` looks in the current layer and then parent
  layers in layer search order.
- Unnamed modules are associated with class loaders, not with module layers.
- A layer can have multiple parent layers, so the layer topology is not limited
  to a single chain.

## Bottom line

If you want a compact mental model, use this one:

- `Module` says what the named module is allowed to see and expose.
- `ModuleLayer` says which named modules exist together at runtime.
- `ClassLoader` says where the bytes come from and how loading is delegated.

And for the common loader-sharing question:

> The same custom class loader can be shared across `ModuleLayer`s, but only if
> each added module can still be legally defined to that loader without name,
> package, or already-defined-class conflicts.
