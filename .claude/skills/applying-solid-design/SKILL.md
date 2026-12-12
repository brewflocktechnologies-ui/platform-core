---
name: applying-solid-design
description: Use when designing or reviewing a class, service or interface in platform-core, when a service method grows past one screen or gains a boolean flag or mode parameter, when adding a second variant of existing behaviour (another channel, routing policy, tenant resolver, assignment strategy), when tempted to add an interface, factory, base class or helper "for later", or when a test needs many mocks.
---

# Applying SOLID in platform-core

SOLID is a way to find the reason a change hurts. It is not a list of patterns to add. In this codebase the opposite error, abstraction with one implementation, is as real as the god class.

## The five, as questions

| Principle | Ask | Example in this repo |
|---|---|---|
| Single responsibility | Who would ask for this class to change? If two different people, split it. | `AgentAssignmentService` changes when assignment rules change; `AllocationService` when the views or bulk distribution change; `HeaderTenantResolver` when authentication changes |
| Open/closed | Is the same `if` or `switch` on a type or mode about to appear in a second place? | Only then extract a strategy. One `switch` in one place is fine, and exhaustive over a sealed type or enum it is better than a hierarchy |
| Liskov substitution | Can every caller use the new implementation without knowing which one it has? | A second `TenantResolver` must keep the contract: return an active tenant's `UUID` or throw `TenantRequiredException` / `TenantNotAllowedException`. Never return `null` |
| Interface segregation | Does a caller depend on methods it does not use? | Repositories extend the empty `Repository` marker and declare only the queries that are used. Do not switch one to `JpaRepository`; it would add `save` and `delete` to entities this service must never write |
| Dependency inversion | Does the rule depend on a detail that will be replaced? | `TenantWebConfig` depends on `TenantResolver`, not on the header; controllers and services only see a `UUID tenantId`. The services depend on repositories, not on `EntityManager` |

## When an interface is justified

Add an interface only when one of these is true today:

1. There are two implementations now.
2. A replacement is planned and written down. `TenantResolver` qualifies: `CLAUDE.md` names the token-based resolver.
3. It is the public API of a module and the implementation must stay hidden (skill `spring-modulith-modules`).

Otherwise inject the concrete class. Mockito mocks classes; "for testing" is not a reason. The same test applies to factories, base classes, generic type parameters and configuration switches.

## Where a rule belongs

- A rule about one row's state goes on the entity: `ChatConversation.assignTo`, `isAssignable`.
- A rule that must hold under concurrency goes in SQL: `claimCapacity`, the unique index.
- A rule that spans aggregates goes in a service method, in one transaction.
- Binding, validation of shape and status codes go in the controller.

## Signals and the cheapest fix

| Signal | Usual fix |
|---|---|
| Boolean or mode parameter | Two methods with names |
| Method needs comments to mark its sections | Extract the sections as private methods; a new class only if they have their own collaborators |
| Test needs more than about five mocks | The class has two jobs; split along the mocks that are used together |
| Same three parameters travel together | A record |
| Subclass overrides a method to do nothing or throw | Wrong hierarchy; use composition or a sealed type |
| "Manager", "Helper", "Util" in a name | Name the concept, or move the method to the type it operates on |
| Copy of a query with one more condition | Keep both. Two explicit queries are clearer than one built dynamically, and each gets its own plan |

## Before adding a class or abstraction

1. Name the change that already happened, or is planned in writing, that this makes cheaper.
2. If there is none, write the direct code. Refactor when the second case arrives; the tests make that safe.
3. Check the module boundaries still verify: `mvn test "-Dtest=ModularityTest"`.
